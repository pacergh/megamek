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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.common.CriticalSlot;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.board.Coords;
import megamek.common.equipment.Minefield;
import megamek.common.equipment.WeaponMounted;
import megamek.common.enums.GamePhase;
import megamek.common.game.Game;
import megamek.common.interfaces.IEntityRemovalConditions;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import megamek.gateway.ViewModel.HexView;
import megamek.gateway.ViewModel.MinefieldView;
import megamek.gateway.ViewModel.State;
import megamek.gateway.ViewModel.UnitView;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ViewModelBuilderTest {

    private Game game;

    @BeforeEach
    void setUp() {
        game = SampleGames.twoUnitGame();
    }

    @Test
    void headerFieldsComeFromTheGame() {
        State state = ViewModelBuilder.build(game, 42);
        assertEquals("state", state.type());
        assertEquals(ViewModelBuilder.SCHEMA_VERSION, state.schemaVersion());
        assertEquals(42, state.seq());
        assertEquals(game.getUUIDString(), state.gameId());
        assertEquals("movement", state.phase());
        assertEquals(3, state.round());
        assertEquals(0, state.activePlayerId());
        assertEquals("Alice", state.activePlayer());
        assertEquals(List.of("Alice", "Bob"), state.players().stream().map(ViewModel.PlayerView::name).toList());
        assertEquals(List.of(1, 2), state.players().stream().map(ViewModel.PlayerView::team).toList());
    }

    /**
     * Play-UI readout (additive in 0.10): a unit at or over the engine's first shutdown heat is listed with the engine's
     * Avoid number; ammunition risk from 19, automatic shutdown at 30 (50 on the TacOps scale); nothing below 14.
     */
    @Test
    void heatRiskUsesTheEnginesThresholds() {
        assertNull(ViewModelBuilder.heatRisk(1, 13, false, false));
        ViewModel.HeatRiskView at14 = ViewModelBuilder.heatRisk(1, 14, false, false);
        assertEquals(new ViewModel.HeatRiskView(1, 14, "shutdown", 4, 14, 19, 30, false), at14);
        assertEquals(megamek.common.rules.HeatShutdownTargets.avoidNumber(18), ViewModelBuilder.heatRisk(1, 18, false, false).shutdownAvoid());
        assertEquals("ammo", ViewModelBuilder.heatRisk(1, 19, false, false).level());
        assertEquals(new ViewModel.HeatRiskView(2, 30, "auto", null, 14, 19, 30, true), ViewModelBuilder.heatRisk(2, 30, true, false));
        assertEquals("ammo", ViewModelBuilder.heatRisk(2, 30, false, true).level());
        assertEquals(50, ViewModelBuilder.heatRisk(2, 30, false, true).autoShutdownHeat());
    }

    /**
     * The additive keys stay out of a frame that has nothing for them (no hit this round, no unit at shutdown heat), so
     * such frames are as they were; with hits, each one names the attack it belongs to.
     */
    @Test
    void additiveReadoutKeysAreAbsentWhenEmpty() throws Exception {
        assertTrue(ViewModelBuilder.fire(game, List.of()).hits().isEmpty());
        State state = ViewModelBuilder.build(game, 1);
        JsonNode json = new ObjectMapper().readTree(Frames.toJson(state));
        assertFalse(json.has("heatRisks"));
        assertTrue(json.has("attacks"));
        assertTrue(json.has("initiative"));
        if (json.has("hits")) {
            for (JsonNode hit : json.get("hits")) {
                assertTrue(hit.get("attackIndex").asInt() < json.get("attacks").size());
            }
        }
    }

    @Test
    void boardFrameHasEveryHexWithElevationAndTerrain() {
        ViewModel.Boards frame = ViewModelBuilder.buildBoards(game, 4);
        assertEquals("board", frame.type());
        assertEquals(4, frame.revision());
        assertEquals(game.getUUIDString(), frame.gameId());
        assertEquals(1, frame.boards().size());
        var board = frame.boards().getFirst();
        assertEquals(SampleGames.WIDTH, board.width());
        assertEquals(SampleGames.HEIGHT, board.height());
        assertEquals(SampleGames.WIDTH * SampleGames.HEIGHT, board.hexes().size());

        HexView hill = hexAt(board.hexes(), 5, 5);
        assertEquals(2, hill.elevation());
        assertTrue(hill.terrain().isEmpty());

        HexView woods = hexAt(board.hexes(), 7, 8);
        assertTrue(woods.terrain().contains("woods:1"), woods.terrain().toString());
        assertTrue(woods.terrain().contains("foliage_elev:2"), woods.terrain().toString());

        HexView water = hexAt(board.hexes(), 2, 14);
        assertEquals(-1, water.elevation());
        assertEquals(List.of("water:1"), water.terrain());
    }

    @Test
    void terrainCarriesItsExits() {
        HexView road = hexAt(ViewModelBuilder.buildBoards(game, 1).boards().getFirst().hexes(), 12, 10);
        assertEquals(List.of("road:1@9"), road.terrain());
    }

    @Test
    void stateNamesTheBoardsButCarriesNoHexes() {
        State state = ViewModelBuilder.build(game, 1, 7);
        assertEquals(7, state.boardRevision());
        assertEquals(List.of(new ViewModel.BoardSummary(0, game.getBoard(0).getBoardName(), SampleGames.WIDTH,
              SampleGames.HEIGHT)), state.boards());
    }

    @Test
    void everyBoardOfAMultiBoardGameIsSent() {
        game.setBoard(1, SampleGames.secondBoard());
        ViewModel.Boards frame = ViewModelBuilder.buildBoards(game, 1);
        assertEquals(List.of(0, 1), frame.boards().stream().map(ViewModel.BoardView::id).toList());
        var second = frame.boards().get(1);
        assertEquals(4 * 3, second.hexes().size());
        assertEquals(1, hexAt(second.hexes(), 1, 1).elevation());
        assertEquals(List.of(0, 1), ViewModelBuilder.build(game, 1).boards().stream()
              .map(ViewModel.BoardSummary::id).toList());
    }

    @Test
    void attacksAreReadFromTheRoundReports() {
        List<ViewModel.AttackView> attacks = ViewModelBuilder.build(game, 1).attacks();
        assertEquals(1, attacks.size(), attacks.toString());
        ViewModel.AttackView attack = attacks.getFirst();
        assertEquals(3, attack.round());
        assertEquals("weapon", attack.kind());
        assertEquals(101, attack.attackerId());
        assertEquals(202, attack.targetId());
        assertEquals("Atlas AS7-D", attack.target());
        assertEquals("Medium Laser", attack.weapon());
        assertEquals(8, attack.toHit());
        assertEquals(9, attack.roll());
        assertEquals(Boolean.TRUE, attack.hit());
        assertEquals(5, attack.damage());
        assertEquals(List.of("CT"), attack.locations());
    }

    @Test
    void victoryIsOnlyReportedInTheVictoryPhase() {
        assertNull(ViewModelBuilder.build(game, 1).victory());
        game.setPhase(GamePhase.VICTORY);
        game.setVictoryPlayerId(1);
        game.setVictoryTeam(Player.TEAM_NONE);
        assertEquals(new ViewModel.VictoryView(false, 1, null, List.of("Bob")), ViewModelBuilder.build(game, 1)
              .victory());
        game.setVictoryPlayerId(Player.PLAYER_NONE);
        game.setVictoryTeam(1);
        assertEquals(new ViewModel.VictoryView(false, null, 1, List.of("Alice")), ViewModelBuilder.build(game, 1)
              .victory());
        game.setVictoryTeam(Player.TEAM_NONE);
        assertTrue(ViewModelBuilder.build(game, 1).victory().draw());
    }

    @Test
    void unitsCarryPositionMovementDamageAndPilot() {
        List<UnitView> units = ViewModelBuilder.build(game, 1).units();
        assertEquals(2, units.size());

        UnitView archer = units.get(0);
        assertEquals(101, archer.id());
        assertEquals("Archer ARC-2R", archer.name());
        assertEquals("Archer", archer.chassis());
        assertEquals("ARC-2R", archer.model());
        assertEquals("Mek", archer.unitType());
        assertEquals("Alice", archer.owner());
        assertEquals(0, archer.ownerId());
        assertEquals(new ViewModel.Position(4, 12), archer.pos());
        assertEquals(1, archer.facing());
        assertEquals(70.0, archer.tonnage());
        assertEquals(new ViewModel.Movement(4, 6, 0), archer.move());
        assertEquals(archer.armorMax(), archer.armorRemaining());
        assertTrue(archer.armorMax() > 0);
        assertEquals(archer.internalMax(), archer.internalRemaining());
        assertFalse(archer.destroyed());
        assertFalse(archer.removed());
        assertTrue(archer.deployed());
        assertEquals(new ViewModel.Pilot("Natasha Kerensky", 2, 3, 0, false, false), archer.pilot());

        UnitView atlas = units.get(1);
        assertEquals(202, atlas.id());
        assertEquals("Atlas AS7-D", atlas.name());
        assertEquals("Bob", atlas.owner());
        assertEquals(new ViewModel.Position(10, 3), atlas.pos());
        assertEquals(3, atlas.facing());
        assertEquals(100.0, atlas.tonnage());
        // Current MP as the engine computes it: the Atlas is 3/5/0, but at 7 heat it loses 1 walking MP.
        assertEquals(new ViewModel.Movement(2, 3, 0), atlas.move());
        assertEquals(atlas.armorMax() - 5, atlas.armorRemaining());
        assertEquals(7, atlas.heat());
        assertEquals(2, atlas.pilot().hits());
        assertEquals(3, atlas.pilot().gunnery());
        assertEquals(4, atlas.pilot().piloting());
    }

    @Test
    void unitsCarryArmorAndStructurePerLocation() {
        UnitView atlas = ViewModelBuilder.build(game, 1).units().get(1);
        assertEquals(List.of("HD", "CT", "RT", "LT", "RA", "LA", "RL", "LL"),
              atlas.locations().stream().map(ViewModel.LocationView::abbr).toList());
        ViewModel.LocationView ct = atlas.locations().get(1);
        assertEquals("Center Torso", ct.name());
        // The fixture took 5 points off the Atlas's front centre torso armor.
        assertEquals(ct.armorMax() - 5, ct.armor());
        assertTrue(ct.armorMax() > 0);
        assertNotNull(ct.rear());
        assertEquals(ct.rearMax(), ct.rear());
        assertEquals(ct.internalMax(), ct.internal());
        assertFalse(ct.destroyed());
        // Arms, legs and head have no rear armor.
        assertNull(atlas.locations().get(4).rear());
        // The per-location numbers add up to the unit totals.
        assertEquals(atlas.armorRemaining(), atlas.locations().stream()
              .mapToInt(l -> l.armor() + ((l.rear() == null) ? 0 : l.rear())).sum());
        assertEquals(atlas.internalMax(), atlas.locations().stream().mapToInt(ViewModel.LocationView::internalMax).sum());
    }

    @Test
    void theTurnListAndInitiativeComeFromTheEngine() {
        State state = ViewModelBuilder.build(game, 1);
        // The fixture's movement phase: Alice's turn, then Bob's; the first is being played.
        assertEquals(List.of(new ViewModel.TurnView(0, null), new ViewModel.TurnView(1, null)), state.turns());
        assertEquals(0, state.turnIndex());
        assertEquals(List.of(), state.initiative(), "no initiative rolled yet");

        game.setupTeams();
        List<megamek.common.Team> teams = game.getTeams();
        teams.forEach(team -> team.getInitiative().addRoll(0, ""));
        // Break any tie the dice made, as the engine does, by rolling again.
        while (teams.get(0).getInitiative().compareTo(teams.get(1).getInitiative()) == 0) {
            teams.forEach(team -> team.getInitiative().addRoll(0, ""));
        }
        List<ViewModel.InitiativeView> initiative = ViewModelBuilder.build(game, 1).initiative();
        assertEquals(2, initiative.size());
        assertEquals(List.of(1, 2), initiative.stream().map(ViewModel.InitiativeView::rank).toList());
        megamek.common.Team winner = (teams.get(0).getInitiative().compareTo(teams.get(1).getInitiative()) > 0)
              ? teams.get(0) : teams.get(1);
        assertEquals(winner.getId(), initiative.get(0).teamId());
        assertEquals(winner.getInitiative().toString(), initiative.get(0).text());
        assertEquals(winner.getInitiative().getRoll(0), initiative.get(0).rolls().get(0));
        assertEquals(1, initiative.get(0).playerIds().size());
        assertNull(initiative.get(0).unitId());
    }

    @Test
    void individualInitiativeIsPerUnit() {
        game.getOptions().getOption(megamek.common.options.OptionsConstants.RPG_INDIVIDUAL_INITIATIVE).setValue(true);
        Entity archer = game.getEntity(101);
        Entity atlas = game.getEntity(202);
        archer.getInitiative().addRoll(0, "");
        atlas.getInitiative().addRoll(0, "");
        while (archer.getInitiative().compareTo(atlas.getInitiative()) == 0) {
            archer.getInitiative().addRoll(0, "");
            atlas.getInitiative().addRoll(0, "");
        }
        List<ViewModel.InitiativeView> initiative = ViewModelBuilder.build(game, 1).initiative();
        assertEquals(2, initiative.size());
        Entity winner = (archer.getInitiative().compareTo(atlas.getInitiative()) > 0) ? archer : atlas;
        assertEquals(winner.getId(), initiative.get(0).unitId());
        assertEquals(List.of(winner.getOwnerId()), initiative.get(0).playerIds());
        assertEquals(winner.getOwner().getTeam(), initiative.get(0).teamId());
        assertEquals(List.of(1, 2), initiative.stream().map(ViewModel.InitiativeView::rank).toList());
    }

    @Test
    void unitsCarryTheirHeatSinkingAndThisRoundsBuildup() {
        Entity atlas = game.getEntity(202);
        atlas.heatBuildup = 6;
        UnitView view = ViewModelBuilder.build(game, 1).units().get(1);
        // The Atlas AS7-D has 20 single heat sinks.
        assertEquals(20, view.heatCapacity());
        assertEquals(atlas.getHeatCapacityWithWater(), view.heatCapacity());
        assertEquals(6, view.heatBuildup());
        assertEquals(7, view.heat());
    }

    @Test
    void unitsCarryTheirCriticalDamage() {
        Mek atlas = (Mek) game.getEntity(202);
        assertEquals(List.of(), ViewModelBuilder.build(game, 1).units().get(1).crits());
        hitSystemSlot(atlas, Mek.LOC_CENTER_TORSO, CriticalSlot.TYPE_SYSTEM, Mek.SYSTEM_ENGINE);
        hitSystemSlot(atlas, Mek.LOC_LEFT_ARM, CriticalSlot.TYPE_SYSTEM, Mek.ACTUATOR_LOWER_ARM);
        WeaponMounted laser = atlas.getWeaponList().stream()
              .filter(w -> w.getDesc().contains("Medium Laser")).findFirst().orElseThrow();
        laser.setHit(true);
        List<ViewModel.CritView> crits = ViewModelBuilder.build(game, 1).units().get(1).crits();
        assertTrue(crits.contains(new ViewModel.CritView("engine", null, atlas.getSystemName(Mek.SYSTEM_ENGINE), 1)),
              crits.toString());
        assertTrue(crits.contains(new ViewModel.CritView("actuator", "LA",
              atlas.getSystemName(Mek.ACTUATOR_LOWER_ARM), 1)), crits.toString());
        assertTrue(crits.contains(new ViewModel.CritView("weapon", atlas.getLocationAbbr(laser.getLocation()),
              laser.getDesc(), 1)), crits.toString());
        assertEquals(3, crits.size(), crits.toString());
    }

    @Test
    void theRoundsCriticalEventsComeFromTheReports() {
        Entity atlas = game.getEntity(202);
        game.addReports(criticalHit(atlas, "Standard Gyro"));
        Report destroyed = new Report(6365); // "*** <data> DESTROYED by <data>! ***"
        destroyed.subject = atlas.getId();
        destroyed.addDesc(atlas);
        destroyed.add("engine destruction");
        game.addReports(List.of(destroyed));
        List<ViewModel.EventView> events = ViewModelBuilder.build(game, 1).events();
        assertEquals(List.of("crit", "destroyed"), events.stream().map(ViewModel.EventView::kind).toList());
        assertEquals(202, events.get(0).unitId());
        assertTrue(events.get(0).text().contains("Standard Gyro"), events.get(0).text());
        assertEquals(202, events.get(1).unitId());
        assertTrue(events.get(1).text().contains("DESTROYED"), events.get(1).text());
        assertEquals(List.of(0, 1), events.stream().map(ViewModel.EventView::index).toList());
        // A seat's copy of the game has no report subjects: the critical hit, which has no unit markup, still
        // belongs to the unit the preceding damage line names.
        List<AttackExtractor.Line> lines = new ArrayList<>();
        for (Report r : criticalHit(atlas, "Engine")) {
            lines.add(new AttackExtractor.Line(r.messageId, -1, r.text()));
        }
        assertEquals(202, EventExtractor.extract(3, lines).getFirst().unitId());
    }

    /** "Atlas takes 5 damage to CT. Critical hit on CT. CRITICAL HIT on <name>." as the engine reports a crit. */
    private static List<Report> criticalHit(Entity target, String name) {
        Report damage = new Report(6065); // "<data> (<data>) takes <data> damage to <data>."
        damage.subject = target.getId();
        damage.addDesc(target);
        damage.add(5);
        damage.add("CT");
        Report location = new Report(6305); // "Critical hit on <data>."
        location.subject = target.getId();
        location.add("CT");
        Report crit = new Report(6225); // "CRITICAL HIT on <data>."
        crit.subject = target.getId();
        crit.add(name);
        return List.of(damage, location, crit);
    }

    private static void hitSystemSlot(Mek mek, int loc, int type, int index) {
        for (int i = 0; i < mek.getNumberOfCriticalSlots(loc); i++) {
            CriticalSlot slot = mek.getCritical(loc, i);
            if ((slot != null) && (slot.getType() == type) && (slot.getIndex() == index)) {
                slot.setHit(true);
                return;
            }
        }
        throw new AssertionError("no such slot");
    }

    @Test
    void aDestroyedLocationReadsZeroAndDestroyed() {
        Entity atlas = game.getEntity(202);
        atlas.destroyLocation(Mek.LOC_LEFT_ARM);
        ViewModel.LocationView arm = ViewModelBuilder.build(game, 1).units().get(1).locations().get(5);
        assertEquals("LA", arm.abbr());
        assertTrue(arm.destroyed());
        assertEquals(0, arm.armor());
        assertEquals(0, arm.internal());
        assertTrue(arm.internalMax() > 0);
    }

    @Test
    void unitsThatLeftTheGameAreListedAsRemovedWithoutPosition() {
        game.removeEntity(202, IEntityRemovalConditions.REMOVE_SALVAGEABLE);
        List<UnitView> units = ViewModelBuilder.build(game, 1).units();
        assertEquals(List.of(101, 202), units.stream().map(UnitView::id).toList());
        UnitView atlas = units.get(1);
        assertTrue(atlas.removed());
        assertNull(atlas.pos());
    }

    @Test
    void logIsPlainTextFromTheRoundReports() {
        List<ViewModel.LogEntry> log = ViewModelBuilder.build(game, 1).log();
        // The previous round is included for context.
        assertEquals(List.of(new ViewModel.LogEntry(2, "Initiative Phase for Round #2"),
              new ViewModel.LogEntry(3, "Initiative Phase for Round #3")), log.subList(0, 2));
        assertTrue(log.stream().anyMatch(l -> l.round() == 3 && l.text().contains("Medium Laser at Atlas AS7-D")),
              log.toString());
    }

    @Test
    void htmlIsFlattenedIntoLines() {
        assertEquals(List.of("Rifleman fires AC/5 at Marauder", "hits (8) & 5 to LT"),
              ViewModelBuilder.plainTextLines(
                    "<span class='info'>Rifleman</span> fires AC/5 at <b>Marauder</b><br>  hits (8)&nbsp;&amp; 5 to LT\n\n"));
    }

    /** The wire contract: the exact JSON field names a web client may rely on. */
    @Test
    void jsonMatchesTheDocumentedSchema() throws Exception {
        game.setPhase(GamePhase.VICTORY);
        game.setupTeams();
        game.getTeams().forEach(team -> team.getInitiative().addRoll(0, ""));
        game.getEntity(101).getWeaponList().getFirst().setHit(true);
        game.addReports(criticalHit(game.getEntity(202), "Engine"));
        game.addMinefield(Minefield.createMinefield(new Coords(3, 4), 0, Minefield.TYPE_CONVENTIONAL, 20));
        game.getEntity(101).heat = 20;
        JsonNode root = new ObjectMapper().readTree(ViewModelBuilder.buildJson(game, 7));
        JsonNode boardFrame = new ObjectMapper().readTree(Frames.toJson(ViewModelBuilder.buildBoards(game, 1)));
        assertEquals(Set.of("type", "schemaVersion", "seq", "gameId", "phase", "round", "activePlayerId",
              "activePlayer", "boardRevision", "boards", "players", "units", "attacks", "victory", "log", "turns",
              "turnIndex", "initiative", "events", "minefields", "hits", "heatRisks"), fieldNames(root));
        assertEquals(Set.of("unitId", "heat", "level", "shutdownAvoid", "firstShutdownHeat", "ammoRiskHeat",
              "autoShutdownHeat", "shutdown"), fieldNames(root.get("heatRisks").get(0)));
        // Additive in 0.10 (the Solaris VII play-UI readout): the round's hits, location by location.
        assertEquals(Set.of("round", "attackIndex", "targetId", "location", "damage", "internal", "armorLeft",
              "internalLeft", "armorDestroyed", "sectionDestroyed"), fieldNames(root.get("hits").get(0)));
        assertEquals(Set.of("pos", "type", "density", "ownerId", "setting"), fieldNames(root.get("minefields").get(0)));
        assertEquals(Set.of("round", "index", "kind", "unitId", "text"), fieldNames(root.get("events").get(0)));
        assertEquals(Set.of("playerId", "unitId"), fieldNames(root.get("turns").get(0)));
        assertEquals(Set.of("teamId", "playerIds", "unitId", "rolls", "text", "rank"),
              fieldNames(root.get("initiative").get(0)));
        assertEquals("state", root.get("type").asText());
        assertEquals(Set.of("id", "name", "width", "height"), fieldNames(root.get("boards").get(0)));
        assertEquals(Set.of("id", "name", "team", "colour", "bot", "observer", "ghost", "done"),
              fieldNames(root.get("players").get(0)));
        assertEquals(Set.of("id", "name", "chassis", "model", "unitType", "ownerId", "owner", "pos", "boardId",
                    "facing", "secondaryFacing", "elevation", "tonnage", "move", "armorRemaining", "armorMax",
                    "internalRemaining", "internalMax", "heat", "shutdown", "prone", "destroyed", "doomed", "deployed",
                    "done", "removed", "pilot", "icon", "locations", "heatCapacity", "heatBuildup", "crits",
                    "hullDown"),
              fieldNames(root.get("units").get(0)));
        assertEquals(Set.of("abbr", "name", "armor", "armorMax", "rear", "rearMax", "internal", "internalMax",
              "destroyed"), fieldNames(root.get("units").get(0).get("locations").get(0)));
        assertEquals(Set.of("kind", "location", "name", "hits"),
              fieldNames(root.get("units").get(0).get("crits").get(0)));
        assertEquals(Set.of("walk", "run", "jump"), fieldNames(root.get("units").get(0).get("move")));
        assertEquals(Set.of("name", "gunnery", "piloting", "hits", "unconscious", "dead"),
              fieldNames(root.get("units").get(0).get("pilot")));
        assertEquals(Set.of("round", "index", "kind", "attackerId", "targetId", "target", "weapon", "toHit", "roll",
              "hit", "damage", "locations"), fieldNames(root.get("attacks").get(0)));
        assertEquals(Set.of("draw", "playerId", "teamId", "winners"), fieldNames(root.get("victory")));
        assertEquals(Set.of("round", "text"), fieldNames(root.get("log").get(0)));
        assertEquals(4, root.get("units").get(0).get("pos").get("x").asInt());

        assertEquals(Set.of("type", "schemaVersion", "gameId", "revision", "boards"), fieldNames(boardFrame));
        assertEquals("board", boardFrame.get("type").asText());
        assertEquals(Set.of("id", "name", "width", "height", "hexes"), fieldNames(boardFrame.get("boards").get(0)));
        assertEquals(Set.of("x", "y", "elevation", "terrain"),
              fieldNames(boardFrame.get("boards").get(0).get("hexes").get(0)));
    }

    @Test
    void minefieldsAreListedByHexWithTheirTypeDensityOwnerAndSetting() {
        // No minefields: the field is left out, so a frame without mines is as before 0.9.
        assertNull(ViewModelBuilder.build(game, 1).minefields());
        game.addMinefield(Minefield.createMinefield(new Coords(6, 2), 1, Minefield.TYPE_VIBRABOMB, 15, 60));
        game.addMinefield(Minefield.createMinefield(new Coords(6, 2), 0, Minefield.TYPE_CONVENTIONAL, 30));
        game.addMinefield(Minefield.createMinefield(new Coords(2, 1), 0, Minefield.TYPE_INFERNO, 10));
        game.addMinefield(Minefield.createMinefield(new Coords(9, 9), 1, Minefield.TYPE_COMMAND_DETONATED, 25));
        game.addMinefield(Minefield.createMinefield(new Coords(9, 9), 1, Minefield.TYPE_ACTIVE, 5));
        List<MinefieldView> mines = ViewModelBuilder.build(game, 1).minefields();
        assertEquals(List.of("inferno", "conventional", "vibrabomb", "command-detonated", "active"),
              mines.stream().map(MinefieldView::type).toList());
        assertEquals(new ViewModel.Position(6, 2), mines.get(1).pos());
        assertEquals(List.of(10, 30, 15, 25, 5), mines.stream().map(MinefieldView::density).toList());
        assertEquals(List.of(0, 0, 1, 1, 1), mines.stream().map(MinefieldView::ownerId).toList());
        // Only a vibrabomb (or EMP mine) has a weight setting.
        assertEquals(60, mines.get(2).setting());
        assertNull(mines.get(1).setting());
        assertEquals("unknown", ViewModelBuilder.mineType(99));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new TreeSet<>();
        List<String> list = new ArrayList<>();
        node.fieldNames().forEachRemaining(list::add);
        names.addAll(list);
        return names;
    }

    private static HexView hexAt(List<HexView> hexes, int x, int y) {
        return hexes.stream().filter(h -> h.x() == x && h.y() == y).findFirst().orElseThrow();
    }
}
