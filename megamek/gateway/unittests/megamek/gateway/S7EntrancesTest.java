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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.Configuration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * R3 + R4 (John's ratification, 2026-11-10): every bout enters from the west (side A, zone 1) and the east (side B,
 * zone 2) - through the painted entrances on the campaign's own boards, along the map edges on a stock board (the
 * mains, the Reaches venues) - and a free-for-all alternates them; Ishiyama is a random layout of its cavern tiles per
 * bout, with every combatant at a random start of its own (Player's Book p.54).
 */
class S7EntrancesTest {

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    static String teamJson() throws Exception {
        return Files.readString(new File(S7MultiUnitTest.TEAM_DIR, S7ScenarioInput.SIDECAR_NAME).toPath());
    }

    static Game teamGame() throws Exception {
        return S7ScenarioInputTest.loadGame(new File(S7MultiUnitTest.TEAM_DIR, "scenario.mms"));
    }

    static List<Integer> starts(Game game, S7ScenarioInput input) {
        return input.seats().stream().map(s -> S7Boards.playerOf(game, s.combatant()).getStartingPos()).toList();
    }

    @Test
    void theMainsDeployWestAndEast() throws Exception {
        for (String main : List.of("factory", "steiner-stadium", "jungle", "davion-arena")) {
            String board = S7ArenaBoards.arena(main).board();
            S7ScenarioInput input = S7ScenarioInput.parse(teamJson().replace("Solaris VII Maps/30x17 Coliseum.board",
                  board));
            Game game = teamGame();
            S7Boards.apply(game, input);
            assertEquals(List.of(Board.START_W, Board.START_W, Board.START_E, Board.START_E), starts(game, input), main);
        }
    }

    @Test
    void ourBoardsEnterThroughTheirWestAndEastZones() throws Exception {
        // A /2 duel names no zone: on our board it still enters through the painted entrances.
        File duel = new File("gateway/scenarios/s7-live-1v1-highmount");
        S7ScenarioInput input = S7ScenarioInput.read(new File(duel, S7ScenarioInput.SIDECAR_NAME));
        Game game = S7ScenarioInputTest.loadGame(new File(duel, "scenario.mms"));
        S7Boards.apply(game, input);
        assertEquals(List.of(Board.encodeCustomDeploymentZoneID(1), Board.encodeCustomDeploymentZoneID(2)),
              starts(game, input));
        Board board = game.getBoard(0);
        assertTrue(board.getCustomDeploymentZone(1).stream().allMatch(c -> c.getX() < board.getWidth() / 2));
        assertTrue(board.getCustomDeploymentZone(2).stream().allMatch(c -> c.getX() > board.getWidth() / 2));
    }

    @Test
    void aFreeForAllAlternatesTheEntrances() throws Exception {
        File ffa = S7MultiUnitTest.FFA_DIR;
        String json = Files.readString(new File(ffa, S7ScenarioInput.SIDECAR_NAME).toPath());
        S7ScenarioInput stock = S7ScenarioInput.parse(json);
        Game game = S7ScenarioInputTest.loadGame(new File(ffa, "scenario.mms"));
        S7Boards.apply(game, stock);
        assertEquals(List.of(Board.START_W, Board.START_E, Board.START_W, Board.START_E), starts(game, stock));
        // On one of our boards (not Defiance): its two entrances, alternately.
        S7ScenarioInput ours = S7ScenarioInput.parse(json.replace("Solaris VII Maps/30x17 Coliseum.board",
              S7ArenaBoards.arena("scrapworks").board()));
        Game game2 = S7ScenarioInputTest.loadGame(new File(ffa, "scenario.mms"));
        S7Boards.apply(game2, ours);
        int w = Board.encodeCustomDeploymentZoneID(1);
        int e = Board.encodeCustomDeploymentZoneID(2);
        assertEquals(List.of(w, e, w, e), starts(game2, ours));
    }

    // R4 -------------------------------------------------------------------------------------------------------------

    static S7ScenarioInput atIshiyama(String boutId) throws Exception {
        S7ArenaBoards.Arena ishiyama = S7ArenaBoards.arena("ishiyama");
        StringBuilder tiles = new StringBuilder();
        for (String tile : ishiyama.tiles()) {
            tiles.append(tiles.isEmpty() ? "" : ", ").append('"').append(tile).append('"');
        }
        String json = teamJson().replace("\"board\": \"Solaris VII Maps/30x17 Coliseum.board\"", "\"board\": \""
              + ishiyama.board() + "\"").replace("\"boardTiles\": null", "\"boardTiles\": {\"cols\": 2, \"boards\": ["
              + tiles + "]}");
        S7ScenarioInput base = S7ScenarioInput.parse(json);
        return S7ScenarioInput.parse(json.replace("\"" + base.boutId() + "\"", "\"" + boutId + "\""));
    }

    @Test
    void ishiyamaIsARandomLayoutOfItsTilesPerBout() throws Exception {
        List<String> set = S7Ishiyama.tileSet(Configuration.boardsDir());
        assertTrue(set.size() >= 40, "the Ishiyama tile set: " + set.size());
        List<String> one = S7Ishiyama.layout("cmbout0000000000000000001", set);
        List<String> two = S7Ishiyama.layout("cmbout0000000000000000002", set);
        assertNotEquals(one, two, "two bouts get different tile arrangements");
        assertEquals(one, S7Ishiyama.layout("cmbout0000000000000000001", set), "a bout's layout is fixed");
        // Each corner is open towards the other three, so the caverns join up; and the four are different tiles.
        for (List<String> layout : List.of(one, two)) {
            assertEquals(4, new HashSet<>(layout).size(), layout.toString());
            for (int i = 0; i < 4; i++) {
                String edges = S7Ishiyama.edges(layout.get(i));
                for (char need : S7Ishiyama.NEEDS.get(i).toCharArray()) {
                    assertTrue(edges.indexOf(need) >= 0, layout.get(i) + " in corner " + i);
                }
            }
        }
        // Over many bouts the layouts vary widely.
        Set<List<String>> seen = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            seen.add(S7Ishiyama.layout("bout-" + i, set));
        }
        assertTrue(seen.size() >= 45, "50 bouts, " + seen.size() + " layouts");
    }

    @Test
    void ishiyamaBoutsDeployAtRandomNotWestAndEast() throws Exception {
        List<List<Coords>> startsByBout = new ArrayList<>();
        for (String boutId : List.of("cmbout0000000000000000001", "cmbout0000000000000000002")) {
            S7ScenarioInput input = atIshiyama(boutId);
            assertTrue(S7Ishiyama.isIshiyama(input));
            Game game = teamGame();
            List<String> applied = S7Boards.apply(game, input);
            Board board = game.getBoard(0);
            assertEquals(20, board.getWidth());
            assertEquals(20, board.getHeight());
            assertTrue(applied.getFirst().startsWith("Ishiyama: this bout's layout"), applied.toString());
            List<Coords> starts = new ArrayList<>();
            Set<Integer> positions = new HashSet<>();
            for (int i = 0; i < input.seats().size(); i++) {
                Player player = S7Boards.playerOf(game, input.seats().get(i).combatant());
                int pos = player.getStartingPos();
                assertTrue(positions.add(pos), "each combatant a start of its own");
                assertFalse(List.of(Board.START_W, Board.START_E, Board.encodeCustomDeploymentZoneID(1) + 99).contains(pos));
                int zone = Board.decodeCustomDeploymentZoneID(pos);
                Set<Coords> hexes = board.getCustomDeploymentZone(zone);
                assertFalse(hexes.isEmpty(), "zone " + zone);
                for (Coords c : hexes) {
                    assertTrue(S7Ishiyama.standable(board.getHex(c)), c.toString());
                    assertTrue(board.isLegalDeployment(c, player));
                }
                starts.add(hexes.iterator().next());
            }
            // Apart from each other (the caverns allow it on a 20x20 for four).
            for (int i = 0; i < starts.size(); i++) {
                for (int j = i + 1; j < starts.size(); j++) {
                    assertTrue(starts.get(i).distance(starts.get(j)) >= 3, starts.toString());
                }
            }
            // Not the west/east entrances: some start is away from both edge bands.
            assertTrue(starts.stream().anyMatch(c -> (c.getX() > 3) && (c.getX() < board.getWidth() - 4)),
                  starts.toString());
            startsByBout.add(starts);
        }
        assertNotEquals(startsByBout.get(0), startsByBout.get(1), "two bouts, different random starts");
    }
}
