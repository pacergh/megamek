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
import megamek.common.game.Game;
import megamek.common.interfaces.IEntityRemovalConditions;
import megamek.gateway.ViewModel.HexView;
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

    @Test
    void boardHasEveryHexWithElevationAndTerrain() {
        var board = ViewModelBuilder.build(game, 1).board();
        assertNotNull(board);
        assertEquals(SampleGames.WIDTH, board.width());
        assertEquals(SampleGames.HEIGHT, board.height());
        assertEquals(1, board.boardCount());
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
              new ViewModel.LogEntry(3, "Initiative Phase for Round #3")), log);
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
        JsonNode root = new ObjectMapper().readTree(ViewModelBuilder.buildJson(game, 7));
        assertEquals(Set.of("type", "schemaVersion", "seq", "gameId", "phase", "round", "activePlayerId",
              "activePlayer", "players", "board", "units", "log"), fieldNames(root));
        assertEquals("state", root.get("type").asText());
        assertEquals(Set.of("id", "name", "width", "height", "boardCount", "hexes"), fieldNames(root.get("board")));
        assertEquals(Set.of("x", "y", "elevation", "terrain"), fieldNames(root.get("board").get("hexes").get(0)));
        assertEquals(Set.of("id", "name", "chassis", "model", "unitType", "ownerId", "owner", "pos", "boardId",
                    "facing", "secondaryFacing", "elevation", "tonnage", "move", "armorRemaining", "armorMax",
                    "internalRemaining", "internalMax", "heat", "shutdown", "prone", "destroyed", "doomed", "deployed",
                    "done", "removed", "pilot"),
              fieldNames(root.get("units").get(0)));
        assertEquals(Set.of("walk", "run", "jump"), fieldNames(root.get("units").get(0).get("move")));
        assertEquals(Set.of("name", "gunnery", "piloting", "hits", "unconscious", "dead"),
              fieldNames(root.get("units").get(0).get("pilot")));
        assertEquals(Set.of("round", "text"), fieldNames(root.get("log").get(0)));
        assertEquals(4, root.get("units").get(0).get("pos").get("x").asInt());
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
