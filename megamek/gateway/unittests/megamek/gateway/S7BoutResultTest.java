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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.common.CriticalSlot;
import megamek.common.Player;
import megamek.common.enums.GamePhase;
import megamek.common.game.Game;
import megamek.common.interfaces.IEntityRemovalConditions;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The s7.bout-result/3 document (/1 plus per-location damage) built from the engine's end-of-game state, case by case. */
class S7BoutResultTest {

    private static final Instant ENDED = Instant.parse("2026-11-08T21:15:30.123Z");

    private S7ScenarioInput bout;
    private Game game;
    private Entity wolverine;
    private Entity shadowHawk;

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    @BeforeEach
    void setUp() throws Exception {
        bout = S7ScenarioInput.read(S7ScenarioInputTest.SAMPLE_INPUT);
        game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        S7PilotLine.apply(game, bout);
        wolverine = game.getEntity(101);
        shadowHawk = game.getEntity(201);
        game.setCurrentRound(7);
        game.setPhase(GamePhase.VICTORY);
    }

    private void sideWins(Entity unit) {
        game.setVictoryPlayerId(Player.PLAYER_NONE);
        game.setVictoryTeam(game.getPlayer(unit.getOwnerId()).getTeam());
    }

    private S7BoutResult.UnitResult unit(S7BoutResult.Document doc, String side) {
        return doc.units().stream().filter(u -> u.side().equals(side)).findFirst().orElseThrow();
    }

    @Test
    void aWinsByDestroyingB() {
        shadowHawk.setInternal(0, Mek.LOC_CENTER_TORSO);
        shadowHawk.setArmor(0, Mek.LOC_CENTER_TORSO);
        shadowHawk.setDestroyed(true);
        game.removeEntity(201, IEntityRemovalConditions.REMOVE_SALVAGEABLE);
        wolverine.getCrew().setHits(3, 0);
        sideWins(wolverine);

        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("s7.bout-result/3", doc.contract());
        assertEquals("cmsample0bout0000000001", doc.boutId());
        assertEquals(game.getUUIDString(), doc.gameId());
        assertEquals("2026-11-08T21:15:30Z", doc.endedAt());
        assertEquals(7, doc.rounds());
        assertEquals("a", doc.outcome().winner());
        assertEquals("destroyed", doc.outcome().reason());

        S7BoutResult.UnitResult a = unit(doc, "a");
        assertEquals(101, a.externalId());
        assertEquals("intact", a.state());
        assertEquals(a.armorMax(), a.armorRemaining());
        assertTrue(a.armorMax() > 0);
        assertEquals(3, a.pilot().hits());
        assertFalse(a.pilot().dead());

        S7BoutResult.UnitResult b = unit(doc, "b");
        assertEquals(201, b.externalId());
        assertEquals("destroyed", b.state());
        assertTrue(b.internalRemaining() < b.internalMax());
        assertFalse(b.pilot().ejected());
    }

    @Test
    void anEjectedPilotLosesButTheMekIsOnlyDamaged() {
        shadowHawk.setArmor(shadowHawk.getArmor(Mek.LOC_LEFT_ARM) - 4, Mek.LOC_LEFT_ARM);
        shadowHawk.getCrew().setEjected(true);
        shadowHawk.setDestroyed(true);
        game.removeEntity(201, IEntityRemovalConditions.REMOVE_EJECTED);
        sideWins(wolverine);

        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("a", doc.outcome().winner());
        assertEquals("ejected", doc.outcome().reason());
        S7BoutResult.UnitResult b = unit(doc, "b");
        assertEquals("damaged", b.state(), "the abandoned 'Mek goes to repair, not the scrapyard");
        assertTrue(b.pilot().ejected());
        assertFalse(b.pilot().dead());
    }

    @Test
    void aKilledPilotIsDeadWithSixHits() {
        wolverine.getCrew().setDead(true);
        wolverine.setDoomed(true);
        wolverine.setArmor(wolverine.getArmor(Mek.LOC_HEAD) - 2, Mek.LOC_HEAD);
        sideWins(shadowHawk);

        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("b", doc.outcome().winner());
        assertEquals("destroyed", doc.outcome().reason());
        S7BoutResult.UnitResult a = unit(doc, "a");
        assertTrue(a.pilot().dead());
        assertEquals(6, a.pilot().hits());
        assertEquals("damaged", a.state());
    }

    @Test
    void theTurnLimitIsATimeoutDraw() {
        ScenarioSeeder.limitRounds(game, 7);
        game.setVictoryPlayerId(Player.PLAYER_NONE);
        game.setVictoryTeam(Player.TEAM_NONE);
        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("draw", doc.outcome().winner());
        assertEquals("timeout", doc.outcome().reason());
    }

    @Test
    void fleeingTheArenaIsASurrender() {
        game.removeEntity(101, IEntityRemovalConditions.REMOVE_IN_RETREAT);
        sideWins(shadowHawk);
        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("b", doc.outcome().winner());
        assertEquals("surrender", doc.outcome().reason());
        assertEquals("intact", unit(doc, "a").state());
    }

    @Test
    void aConcessionIsASurrender() {
        // What a browser seat's "concede" does: the engine's forced victory for the other side (SeatManager.concede).
        game.setForceVictory(true);
        sideWins(shadowHawk);
        S7BoutResult.Document doc = S7BoutResult.build(game, bout, ENDED);
        assertEquals("b", doc.outcome().winner());
        assertEquals("surrender", doc.outcome().reason());
        assertEquals("intact", unit(doc, "a").state());
    }

    @Test
    void aWinnerByPlayerIdAlsoMaps() {
        game.setVictoryPlayerId(shadowHawk.getOwnerId());
        game.setVictoryTeam(Player.TEAM_NONE);
        assertEquals("b", S7BoutResult.build(game, bout, ENDED).outcome().winner());
    }

    @Test
    void theJsonIsTheContractsShape() throws Exception {
        game.setVictoryTeam(Player.TEAM_NONE);
        game.setVictoryPlayerId(Player.PLAYER_NONE);
        game.getOptions().getOption(OptionsConstants.VICTORY_USE_GAME_TURN_LIMIT).setValue(false);
        JsonNode json = new ObjectMapper().readTree(S7BoutResult.toJson(S7BoutResult.build(game, bout, ENDED)));
        assertEquals(List.of("contract", "boutId", "gameId", "endedAt", "rounds", "outcome", "units", "log"),
              iterate(json));
        assertEquals(List.of("winner", "reason"), iterate(json.get("outcome")));
        assertEquals(List.of("side", "externalId", "state", "armorRemaining", "armorMax", "internalRemaining",
              "internalMax", "pilot", "damage"), iterate(json.get("units").get(0)));
        assertEquals(List.of("locations", "destroyedEquipment"), iterate(json.get("units").get(0).get("damage")));
        assertEquals(List.of("loc", "armor", "armorMax", "rear", "rearMax", "internal", "internalMax", "destroyed",
              "blownOff", "crits"), iterate(json.get("units").get(0).get("damage").get("locations").get(1)));
        // A location without rear armour leaves rear/rearMax out.
        assertFalse(json.get("units").get(0).get("damage").get("locations").get(0).has("rear"));
        assertEquals(List.of("hits", "dead", "ejected"), iterate(json.get("units").get(0).get("pilot")));
        assertFalse(json.has("salvage"), "salvage is the GM's call in the manager");
        assertEquals("other", json.get("outcome").get("reason").asText());
        assertTrue(json.get("log").isArray());
    }

    @Test
    void eachMeksDamageIsReportedByLocation() {
        // Wolverine: armour off the left arm, structure off the right torso, a crit on the centre torso's engine.
        int la = wolverine.getLocationFromAbbr("LA");
        int rt = wolverine.getLocationFromAbbr("RT");
        int ct = wolverine.getLocationFromAbbr("CT");
        int laMax = wolverine.getOArmor(la);
        wolverine.setArmor(laMax - 5, la);
        wolverine.setInternal(wolverine.getOInternal(rt) - 2, rt);
        wolverine.setArmor(wolverine.getOArmor(ct, true) - 1, ct, true);
        int engineSlot = -1;
        for (int slot = 0; slot < wolverine.getNumberOfCriticalSlots(ct); slot++) {
            CriticalSlot cs = wolverine.getCritical(ct, slot);
            if ((cs != null) && (cs.getType() == CriticalSlot.TYPE_SYSTEM) && (cs.getIndex() == Mek.SYSTEM_ENGINE)) {
                cs.setHit(true);
                engineSlot = slot;
                break;
            }
        }
        sideWins(wolverine);
        S7BoutResult.UnitResult a = unit(S7BoutResult.build(game, bout, ENDED), "a");
        S7BoutResult.UnitDamage damage = a.damage();
        assertEquals(wolverine.locations(), damage.locations().size());
        S7BoutResult.LocationDamage arm = damage.locations().stream().filter(l -> l.loc().equals("LA")).findFirst().orElseThrow();
        assertEquals(laMax - 5, arm.armor());
        assertEquals(laMax, arm.armorMax());
        assertNull(arm.rear());
        S7BoutResult.LocationDamage torso = damage.locations().stream().filter(l -> l.loc().equals("RT")).findFirst().orElseThrow();
        assertEquals(torso.internalMax() - 2, torso.internal());
        S7BoutResult.LocationDamage centre = damage.locations().stream().filter(l -> l.loc().equals("CT")).findFirst().orElseThrow();
        assertEquals(centre.rearMax() - 1, centre.rear());
        assertEquals(List.of(new S7BoutResult.Crit(engineSlot + 1, "Engine", true)), centre.crits());
        assertFalse(centre.destroyed());
        assertTrue(damage.destroyedEquipment().isEmpty());
    }

    private static List<String> iterate(JsonNode node) {
        List<String> names = new java.util.ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
