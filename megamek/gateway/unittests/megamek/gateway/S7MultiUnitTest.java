/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MegaMek.
 *
 * MegaMek is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MegaMek is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MegaMek was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */

package megamek.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import megamek.common.Player;
import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.options.OptionsConstants;
import megamek.common.scenario.ScenarioLoader;
import megamek.common.units.Crew;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The manager's {@code s7.scenario-input/3} documents (a 2v2 and a four-entrant free-for-all, its generator's own
 * output, byte-identical to its {@code tests/fixtures/}) read into the one sides-and-combatants model, every
 * combatant's pilot line and SPAs applied, and the {@code s7.bout-result/2} sample's shape matching the records the
 * gateway writes. The {@code /1} and {@code /2} samples still load, as two one-unit sides.
 */
class S7MultiUnitTest {

    static final File TEAM_DIR = new File("gateway/scenarios/s7-sample-bout-v3-team");
    static final File FFA_DIR = new File("gateway/scenarios/s7-sample-bout-v3-ffa");
    static final File RESULT_V2 = new File("gateway/scenarios/s7-sample-bout-result-v2.json");

    /** Economy phase 1: what the gateway writes now, /2 plus each unit's damage by location. */
    static final File RESULT_V4 = new File("gateway/scenarios/s7-sample-bout-result-v4.json");

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    static S7ScenarioInput team() throws Exception {
        return S7ScenarioInput.read(new File(TEAM_DIR, S7ScenarioInput.SIDECAR_NAME));
    }

    static Game load(File dir) throws Exception {
        return (Game) new ScenarioLoader(new File(dir, "scenario.mms")).load().createGame();
    }

    @Test
    void readsTheManagersTwoVersusTwo() throws Exception {
        S7ScenarioInput input = team();
        assertEquals(S7ScenarioInput.CONTRACT, input.contract());
        assertTrue(input.isMultiUnit());
        assertEquals("two_v_two", input.format());
        assertEquals(List.of("a", "b"), input.sides().stream().map(S7ScenarioInput.Side::side).toList());
        assertEquals(List.of(101, 102, 201, 202), input.seats().stream().map(S7ScenarioInput.Seat::externalId).toList());
        assertEquals(List.of("a1", "a2", "b1", "b2"), input.seats().stream().map(S7ScenarioInput.Seat::label).toList());
        S7ScenarioInput.Combatant kai = input.side("a").units().getFirst();
        assertEquals("Blackhearts: Kai Vance", kai.faction());
        // the bridge fields are /2's, unchanged
        assertEquals(2, kai.pilot().edge());
        assertEquals(1, kai.pilot().woundPenalty());
        assertTrue(kai.pilot().spas().stream().anyMatch(spa -> spa.id().equals("sniper")));
        assertNull(input.side("a").zone());
    }

    @Test
    void readsTheManagersFreeForAll() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(new File(FFA_DIR, S7ScenarioInput.SIDECAR_NAME));
        assertTrue(input.isFreeForAll());
        assertEquals(List.of("a", "b", "c", "d"), input.sides().stream().map(S7ScenarioInput.Side::side).toList());
        assertEquals(List.of("W", "E", "N", "S"), input.sides().stream().map(S7ScenarioInput.Side::deploy).toList());
        assertEquals(List.of("a", "b", "c", "d"), input.seats().stream().map(S7ScenarioInput.Seat::label).toList());
    }

    @Test
    void theOlderVersionsReadAsTwoOneUnitSides() throws Exception {
        for (File file : List.of(S7ScenarioInputTest.SAMPLE_INPUT, S7ScenarioInputTest.SAMPLE_V2_INPUT)) {
            S7ScenarioInput input = S7ScenarioInput.read(file);
            assertEquals(S7ScenarioInput.DUEL, input.format());
            assertEquals(2, input.seats().size());
            assertEquals(101, input.side("a").unit().externalId());
            assertNull(input.side("b").zone());
            assertTrue(!input.isMultiUnit());
        }
    }

    @Test
    void refusesMalformedMultiUnitDocuments() throws Exception {
        String team = Files.readString(new File(TEAM_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
        String ffa = Files.readString(new File(FFA_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
        // an FFA needs three sides at least, a team bout exactly two
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replace("\"two_v_two\"",
              "\"ffa\"")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(ffa.replace("\"format\": \"ffa\"",
              "\"format\": \"two_v_two\"")));
        // ids distinct, factions distinct, sides in order, a known format, a zone in range
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replace("\"externalId\": 202",
              "\"externalId\": 101")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replace(
              "\"faction\": \"Blackhearts: Mara Quist\"", "\"faction\": \"Blackhearts: Kai Vance\"")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replace("\"side\": \"b\"",
              "\"side\": \"c\"")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replace("\"two_v_two\"",
              "\"five_v_five\"")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(team.replaceFirst("\"zone\": null",
              "\"zone\": 32")));
        // a /3 side needs its zone field (null for the edge): every field is required
        assertThrows(Exception.class, () -> S7ScenarioInput.parse(team.replaceFirst("\"zone\": null,", "")));
        S7ScenarioInput zoned = S7ScenarioInput.parse(team.replaceFirst("\"zone\": null", "\"zone\": 2"));
        assertEquals(2, zoned.side("a").zone());
        // a tiled board: whole rows, and board names the first tile
        String tiled = team.replace("\"boardTiles\": null", "\"boardTiles\": {\"cols\": 2, \"boards\": "
              + "[\"Solaris VII Maps/30x17 Coliseum.board\", \"x.board\", \"y.board\", \"z.board\"]}");
        assertEquals(2, S7ScenarioInput.parse(tiled).boardTiles().cols());
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(tiled.replace("\"cols\": 2",
              "\"cols\": 3")));
        assertThrows(IllegalArgumentException.class, () -> S7ScenarioInput.parse(tiled.replace(
              "[\"Solaris VII Maps/30x17 Coliseum.board\", ", "[\"w.board\", ")));
    }

    @Test
    void theTwoVersusTwoLoadsOnTwoTeamsWithEveryPilotLineApplied() throws Exception {
        S7ScenarioInput input = team();
        Game game = load(TEAM_DIR);
        assertEquals(4, game.getPlayersList().size());
        for (S7ScenarioInput.Seat seat : input.seats()) {
            Player owner = game.getPlayer(game.getEntity(seat.externalId()).getOwnerId());
            assertEquals(seat.combatant().faction(), owner.getName());
            assertEquals(seat.sideId().equals("a") ? 1 : 2, owner.getTeam(), seat.label());
        }
        List<String> lines = S7PilotLine.apply(game, input);
        assertEquals(4, lines.size());
        List<String> spas = S7PilotSpas.apply(game, input);
        assertEquals(5, spas.size(), "the game options line and one per combatant");
        Crew kai = game.getEntity(101).getCrew();
        assertEquals(4, kai.getGunnery());
        assertTrue(kai.getOptions().booleanOption(OptionsConstants.GUNNERY_SNIPER));
        Crew ivo = game.getEntity(202).getCrew();
        assertEquals(4, ivo.getGunnery());
        assertEquals(0, ivo.getOptions().intOption(OptionsConstants.EDGE));
        Crew dex = game.getEntity(201).getCrew();
        assertTrue(dex.getOptions().booleanOption(OptionsConstants.PILOT_MELEE_SPECIALIST));
    }

    @Test
    void theFreeForAllPutsEveryoneOnNoTeam() throws Exception {
        Game game = load(FFA_DIR);
        assertEquals(4, game.getPlayersList().size());
        for (Player player : game.getPlayersList()) {
            assertEquals(Player.TEAM_NONE, player.getTeam(), player.getName());
        }
        Player a = game.getPlayersList().get(0);
        Player b = game.getPlayersList().get(1);
        assertTrue(a.isEnemyOf(b) && b.isEnemyOf(a));
    }

    @Test
    void theResultSampleIsTheShapeTheGatewayWrites() throws Exception {
        // Unknown fields fail; a missing one is allowed (rear armour is left out of a location that has none), and the
        // round trip below proves every field the gateway writes is the sample's.
        ObjectMapper strict = new ObjectMapper()
              .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        JsonNode sample = strict.readTree(RESULT_V4);
        S7BoutResult.DocumentV2 document = strict.treeToValue(sample, S7BoutResult.DocumentV2.class);
        assertEquals(S7BoutResult.CONTRACT_V2, document.contract());
        assertEquals("s7.bout-result/4", document.contract());
        // what the gateway serializes is the sample, field for field (nulls written, not dropped)
        assertEquals(sample, strict.readTree(S7BoutResult.toJson(document)));
        assertNull(document.units().getFirst().outRound());
        assertEquals(202, document.units().get(1).killedBy());
        S7BoutResult.UnitDamage damage = document.units().getFirst().damage();
        assertEquals(8, damage.locations().size());
        assertEquals("Medium Laser", damage.destroyedEquipment().getFirst().name());
    }

    @Test
    void theOldResultSampleIsTheSameDocumentWithoutTheDamage() throws Exception {
        // /4 is /2 plus damage: every /2 field is unchanged.
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode v4 = (ObjectNode) mapper.readTree(RESULT_V4);
        v4.put("contract", "s7.bout-result/2");
        v4.withArray("units").forEach(u -> ((ObjectNode) u).remove("damage"));
        assertEquals(mapper.readTree(RESULT_V2), v4);
    }
}
