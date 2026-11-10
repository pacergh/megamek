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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.scenario.ScenarioLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * A1: a multi-unit bout put on the board its scenario-input names (one file, or tiles assembled), with each side's
 * players in the board's painted deployment zone, so teams start apart.
 */
class S7BoardsTest {

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    @Test
    void aTeamBoutAtDefianceLoadsItsBoardWithTheSidesInTheirZones() throws Exception {
        String json = Files.readString(new File(S7MultiUnitTest.TEAM_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
        String defiance = S7ArenaBoards.arena("defiance-arena").board();
        json = json.replace("\"board\": \"Solaris VII Maps/30x17 Coliseum.board\"", "\"board\": \"" + defiance + "\"")
              .replaceFirst("\"zone\": null", "\"zone\": 1").replaceFirst("\"zone\": null", "\"zone\": 2");
        S7ScenarioInput input = S7ScenarioInput.parse(json);
        Game game = (Game) new ScenarioLoader(new File(S7MultiUnitTest.TEAM_DIR, "scenario.mms")).load().createGame();
        assertEquals(30, game.getBoard(0).getWidth(), "the scenario's own map (the Coliseum)");
        List<String> applied = S7Boards.apply(game, input);
        assertEquals(3, applied.size(), applied.toString());
        assertTrue(applied.get(1).contains("zone 1") && applied.get(2).contains("zone 2"), applied.toString());
        Board board = game.getBoard(0);
        assertEquals(36, board.getWidth());
        assertEquals(25, board.getHeight());
        for (S7ScenarioInput.Seat seat : input.seats()) {
            Player player = S7Boards.playerOf(game, seat.combatant());
            int zone = seat.sideId().equals("a") ? 1 : 2;
            assertEquals(Board.encodeCustomDeploymentZoneID(zone), player.getStartingPos(), seat.label());
            Coords inZone = board.getCustomDeploymentZone(zone).iterator().next();
            assertTrue(board.isLegalDeployment(inZone, player), seat.label());
            Coords otherZone = board.getCustomDeploymentZone(3 - zone).iterator().next();
            assertFalse(board.isLegalDeployment(otherZone, player), seat.label() + " may not start in the other zone");
        }
    }

    @Test
    void aTiledBoardIsAssembled() throws Exception {
        S7ArenaBoards.Arena ishiyama = S7ArenaBoards.arena("ishiyama");
        String json = Files.readString(new File(S7MultiUnitTest.TEAM_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
        StringBuilder tiles = new StringBuilder();
        for (String tile : ishiyama.tiles()) {
            tiles.append(tiles.isEmpty() ? "" : ", ").append('"').append(tile).append('"');
        }
        json = json.replace("\"board\": \"Solaris VII Maps/30x17 Coliseum.board\"", "\"board\": \"" + ishiyama.board()
              + "\"").replace("\"boardTiles\": null", "\"boardTiles\": {\"cols\": 2, \"boards\": [" + tiles + "]}");
        Board board = S7Boards.load(S7ScenarioInput.parse(json));
        assertEquals(20, board.getWidth());
        assertEquals(20, board.getHeight());
    }

    @Test
    void aMissingBoardOrAPathOutsideTheBoardsDirectoryIsRefused() throws Exception {
        String json = Files.readString(new File(S7MultiUnitTest.TEAM_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
        S7ScenarioInput missing = S7ScenarioInput.parse(json.replace("30x17 Coliseum.board", "99x99 Nowhere.board"));
        assertThrows(IllegalArgumentException.class, () -> S7Boards.load(missing));
        assertThrows(IllegalArgumentException.class, () -> S7Boards.resolve("../secrets.board"));
        assertThrows(IllegalArgumentException.class, () -> S7Boards.resolve("/etc/hosts"));
    }

    @Test
    void aDuelsBoardIsItsScenariosOwnMapAndItsSidesEnterWestAndEast() throws Exception {
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_V2_MMS);
        Board before = game.getBoard(0);
        S7ScenarioInput input = S7ScenarioInput.read(S7ScenarioInputTest.SAMPLE_V2_INPUT);
        List<String> applied = S7Boards.apply(game, input);
        assertTrue(before == game.getBoard(0));
        // R3: a stock board (here AGoAC's Grassland) - its west and east edges, whatever the MMS said (N/S).
        assertEquals(List.of(Board.START_W, Board.START_E), input.seats().stream()
              .map(seat -> S7Boards.playerOf(game, seat.combatant()).getStartingPos()).toList(), applied.toString());
    }
}
