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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.options.OptionsConstants;
import megamek.common.scenario.ScenarioLoader;
import megamek.common.units.Crew;
import megamek.common.units.Entity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The campaign manager's s7.scenario-input/1 document, as its local orchestrator writes it, and the pilot line it
 * carries applied to the scenario MegaMek loads from the same bout. The fixture was produced by the manager's own
 * generator.
 */
class S7ScenarioInputTest {

    static final File SAMPLE_DIR = new File("gateway/scenarios/s7-sample-bout");
    static final File SAMPLE_MMS = new File(SAMPLE_DIR, "scenario.mms");
    static final File SAMPLE_INPUT = new File(SAMPLE_DIR, S7ScenarioInput.SIDECAR_NAME);

    @TempDir
    Path temp;

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    @Test
    void readsTheManagersDocument() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(SAMPLE_INPUT);
        assertEquals(S7ScenarioInput.CONTRACT, input.contract());
        assertEquals("cmsample0bout0000000001", input.boutId());
        assertEquals("AGoAC Maps/16x17 Grassland 2.board", input.board());
        S7ScenarioInput.Side a = input.side("a");
        assertEquals(101, a.unit().externalId());
        assertEquals("Wolverine WVR-6R", a.unit().fullname());
        assertEquals("Blackhearts: Kai Vance", a.faction());
        assertEquals(2, a.pilot().edge());
        assertEquals(1, a.pilot().toughness());
        assertEquals(1, a.pilot().initiativeModifier());
        assertEquals(1, a.pilot().woundPenalty());
        assertEquals(1, a.pilot().hits());
        assertEquals("Vector", a.pilot().callsign());
        assertNull(a.unit().mulId());
        S7ScenarioInput.Side b = input.side("b");
        assertEquals(201, b.unit().externalId());
        assertEquals(-1, b.pilot().toughness());
        assertEquals(-1, b.pilot().initiativeModifier());
        // The document carries the very MMS the orchestrator writes beside it.
        assertEquals(Files.readString(SAMPLE_MMS.toPath()), input.mms());
    }

    @Test
    void refusesOtherContractsAndBrokenDocuments() throws Exception {
        String json = Files.readString(SAMPLE_INPUT.toPath());
        assertThrows(IllegalArgumentException.class,
              () -> S7ScenarioInput.parse(json.replace("s7.scenario-input/1", "s7.scenario-input/2")));
        // a missing pilot value is a contract mismatch, not a zero
        assertThrows(Exception.class, () -> S7ScenarioInput.parse(json.replace("\"edge\": 2,", "")));
        assertThrows(Exception.class, () -> S7ScenarioInput.parse(json.replace("\"edge\": 2,", "\"edge\": null,")));
        assertThrows(IllegalArgumentException.class,
              () -> S7ScenarioInput.parse(json.replace("\"externalId\": 201", "\"externalId\": 101")));
        assertThrows(IllegalArgumentException.class,
              () -> S7ScenarioInput.parse(json.replace("\"side\": \"b\"", "\"side\": \"a\"")));
        assertThrows(IllegalArgumentException.class,
              () -> S7ScenarioInput.parse(json.replace("\"boutId\": \"cmsample0bout0000000001\"", "\"boutId\": \"\"")));
        // unknown fields are fine (the manager may add optional ones within the same version)
        S7ScenarioInput extra = S7ScenarioInput.parse(json.replace("\"title\":", "\"venue\": \"x\", \"title\":"));
        assertEquals("cmsample0bout0000000001", extra.boutId());
    }

    @Test
    void findsTheSidecarBesideTheScenario() throws Exception {
        assertEquals(SAMPLE_INPUT.getAbsoluteFile(), S7ScenarioInput.locate(SAMPLE_MMS, null));
        File explicit = new File("elsewhere.json");
        assertEquals(explicit, S7ScenarioInput.locate(SAMPLE_MMS, explicit));
        assertNull(S7ScenarioInput.locate(new File("gateway/scenarios/GatewayTestDuel.mms"), null));
        assertNull(S7ScenarioInput.locate(null, null));
    }

    @Test
    void refusesAScenarioFromAnotherBout() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(SAMPLE_INPUT);
        input.checkScenario(SAMPLE_MMS);
        Path other = temp.resolve("other.mms");
        Files.writeString(other, Files.readString(SAMPLE_MMS.toPath()).replace("cmsample0bout0000000001", "cmOther"),
              StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> input.checkScenario(other.toFile()));
        // a hand-written scenario without the manager's bout line is accepted
        input.checkScenario(new File("gateway/scenarios/GatewayTestDuel.mms"));
    }

    @Test
    void appliesThePilotLineToEachSidesUnit() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(SAMPLE_INPUT);
        Game game = loadGame(SAMPLE_MMS);
        Crew kaiBefore = game.getEntity(101).getCrew();
        assertEquals(3, kaiBefore.getGunnery());
        assertEquals(0, kaiBefore.getToughness(0));

        List<String> applied = S7PilotLine.apply(game, input);
        assertEquals(2, applied.size());

        for (String option : S7PilotLine.GAME_OPTIONS) {
            assertTrue(game.getOptions().booleanOption(option), option);
        }
        Entity wolverine = game.getEntity(101);
        Crew kai = wolverine.getCrew();
        assertEquals("Kai Vance", kai.getName());
        assertEquals(2, kai.getOptions().intOption(OptionsConstants.EDGE));
        assertEquals(1, kai.getToughness(0));
        assertEquals(1, kai.getInitBonus());
        assertEquals(1, kai.getHits());
        // wound penalty +1 on both BattleTech targets: gunnery 3 -> 4, piloting 4 -> 5
        assertEquals(4, kai.getGunnery());
        assertEquals(5, kai.getPiloting());
        assertFalse(kai.isUnconscious());
        assertTrue(wolverine.shouldUseEdge(OptionsConstants.EDGE_WHEN_HEAD_HIT), "the engine will spend Kai's edge");

        Crew dex = game.getEntity(201).getCrew();
        assertEquals(1, dex.getOptions().intOption(OptionsConstants.EDGE));
        assertEquals(-1, dex.getToughness(0));
        assertEquals(-1, dex.getInitBonus());
        assertEquals(6, dex.getGunnery());
        assertEquals(7, dex.getPiloting());
    }

    @Test
    void aCriticalPilotStartsUnconsciousWithoutAModifier() throws Exception {
        String json = Files.readString(SAMPLE_INPUT.toPath()).replace("\"woundPenalty\": 2",
              "\"woundPenalty\": " + S7PilotLine.UNCONSCIOUS_WOUND_PENALTY);
        S7ScenarioInput input = S7ScenarioInput.parse(json);
        Game game = loadGame(SAMPLE_MMS);
        S7PilotLine.apply(game, input);
        Crew dex = game.getEntity(201).getCrew();
        assertTrue(dex.isUnconscious());
        assertFalse(dex.isDead());
        assertEquals(4, dex.getGunnery());
        assertEquals(5, dex.getPiloting());
    }

    @Test
    void skillsStayWithinTheEnginesRange() throws Exception {
        String json = Files.readString(SAMPLE_INPUT.toPath()).replace("\"gunnery\": 4", "\"gunnery\": 7");
        Game game = loadGame(SAMPLE_MMS);
        S7PilotLine.apply(game, S7ScenarioInput.parse(json));
        assertEquals(Crew.MAX_SKILL, game.getEntity(201).getCrew().getGunnery());
    }

    @Test
    void refusesADocumentWhoseUnitIsNotInTheScenario() throws Exception {
        String json = Files.readString(SAMPLE_INPUT.toPath()).replace("\"externalId\": 201", "\"externalId\": 202");
        Game game = loadGame(SAMPLE_MMS);
        assertThrows(IllegalArgumentException.class, () -> S7PilotLine.apply(game, S7ScenarioInput.parse(json)));
    }

    @Test
    void theRoundLimitIsTheEnginesGameTurnLimitWhenNobodyWatches() throws Exception {
        Game bout = loadGame(SAMPLE_MMS);
        assertFalse(ScenarioSeeder.hasWatcherSlot(bout), "both factions of a campaign bout have a unit");
        GatewayMain.prepareGame(null, true, 12).accept(bout);
        assertTrue(bout.getOptions().booleanOption(OptionsConstants.VICTORY_USE_GAME_TURN_LIMIT));
        assertEquals(12, bout.getOptions().intOption(OptionsConstants.VICTORY_GAME_TURN_LIMIT));

        Game spike = loadGame(new File("gateway/scenarios/GatewaySpikeDuel.mms"));
        assertTrue(ScenarioSeeder.hasWatcherSlot(spike), "the spike's Observer faction is the watcher's slot");
        GatewayMain.prepareGame(null, true, 12).accept(spike);
        assertFalse(spike.getOptions().booleanOption(OptionsConstants.VICTORY_USE_GAME_TURN_LIMIT),
              "with a watcher, the watcher's /victory ends the game as before");
    }

    @Test
    void serverPortForTheGatewayOffset() {
        assertEquals(2350, GatewayMain.serverPort(List.of("-port", "2350")));
        assertEquals(2346, GatewayMain.serverPort(List.of()));
    }

    static Game loadGame(File mms) throws Exception {
        return (Game) new ScenarioLoader(mms).load().createGame();
    }
}
