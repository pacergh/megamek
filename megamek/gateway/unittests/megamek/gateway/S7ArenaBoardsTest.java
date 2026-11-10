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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.common.Hex;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.units.Terrains;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The campaign's own arena boards (B1) and the training simulator's map pool (B2). The boards are checked as the engine reads them: loaded from the file text,
 * valid, the class's size, every zone a place to stand, four entrances (west, east, north, south: E1) and a walking route
 * between every two of them (so a
 * 'Mech without jump jets can always reach its opponent; Class 1 boards must also have jump features).
 */
class S7ArenaBoardsTest {

    static final File OUT = new File("gateway/boards");
    static final File STOCK = new File("data/boards");

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    static Board read(String text) {
        Board board = new Board();
        board.load(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        return board;
    }

    static List<S7ArenaBoards.Arena> generated() {
        return S7ArenaBoards.ARENAS.stream().filter(S7ArenaBoards.Arena::generated).toList();
    }

    @Test
    void theRosterIsTwentyFiveArenasFiveMainsTwentyOfOurOwn() {
        assertEquals(25, S7ArenaBoards.ARENAS.size());
        assertEquals(20, generated().size());
        assertEquals(5, S7ArenaBoards.ARENAS.stream().filter(a -> a.arenaClass() == 5).count());
        for (String district : List.of("cathay", "blackhills", "kobe", "montenegro", "silesia")) {
            List<Integer> classes = S7ArenaBoards.ARENAS.stream().filter(a -> a.district().equals(district))
                  .map(S7ArenaBoards.Arena::arenaClass).sorted().toList();
            assertEquals(List.of(1, 2, 3, 4, 5), classes, district);
        }
        assertEquals(Set.of(), S7ArenaBoards.ARENAS.stream().filter(a -> (a.arenaClass() == 5) == a.generated())
              .map(S7ArenaBoards.Arena::key).collect(java.util.stream.Collectors.toSet()), "mains stock, rest ours");
    }

    @Test
    void everyGeneratedBoardIsValidSizedByClassAndHasItsZones() {
        for (S7ArenaBoards.Arena arena : generated()) {
            Board board = read(S7ArenaBoards.boardText(arena, S7ArenaBoards.toBoard(arena, S7ArenaBoards.paint(arena))));
            List<String> errors = new ArrayList<>();
            assertTrue(board.isValid(errors), arena.name() + ": " + errors);
            int[] size = arena.multiFormat() ? S7ArenaBoards.DEFIANCE_SIZE
                  : S7ArenaBoards.SIZE_BY_CLASS.get(arena.arenaClass());
            assertEquals(size[0], board.getWidth(), arena.name());
            assertEquals(size[1], board.getHeight(), arena.name());
            int zones = arena.multiFormat() ? 8 : 4;
            assertEquals(zones, board.getCustomDeploymentZones().size(), arena.name());
            for (int zone = 1; zone <= zones; zone++) {
                Set<Coords> hexes = board.getCustomDeploymentZone(zone);
                assertFalse(hexes.isEmpty(), arena.name() + " zone " + zone);
                for (Coords c : hexes) {
                    assertTrue(standable(board.getHex(c)), arena.name() + " zone " + zone + " at " + c);
                }
            }
            // E1 (2026-11-10): four entrances - 1 west, 2 east, 3 north, 4 south - each on its own edge, none sharing
            // a hex, and a walking route between every two of them (so opposite pairs and a melee all connect).
            Set<Coords> west = board.getCustomDeploymentZone(S7ArenaBoards.WEST);
            Set<Coords> east = board.getCustomDeploymentZone(S7ArenaBoards.EAST);
            Set<Coords> north = board.getCustomDeploymentZone(S7ArenaBoards.NORTH);
            Set<Coords> south = board.getCustomDeploymentZone(S7ArenaBoards.SOUTH);
            List<Set<Coords>> four = List.of(west, east, north, south);
            for (int i = 0; i < 4; i++) {
                for (int j = i + 1; j < 4; j++) {
                    Set<Coords> other = four.get(j);
                    assertTrue(four.get(i).stream().noneMatch(other::contains),
                          arena.name() + ": zones " + (i + 1) + " and " + (j + 1) + " overlap");
                }
            }
            int w = board.getWidth();
            int h = board.getHeight();
            assertTrue(west.stream().allMatch(c -> c.getX() <= 2), arena.name() + ": zone 1 is not on the west edge");
            assertTrue(east.stream().allMatch(c -> c.getX() >= w - 3), arena.name() + ": zone 2 is not on the east edge");
            assertTrue(north.stream().allMatch(c -> c.getY() <= 1), arena.name() + ": zone 3 is not on the north edge");
            assertTrue(south.stream().allMatch(c -> c.getY() >= h - 2), arena.name() + ": zone 4 is not on the south edge");
            assertTrue(west.stream().anyMatch(c -> c.getX() == 0), arena.name() + ": zone 1 reaches the west edge");
            assertTrue(east.stream().anyMatch(c -> c.getX() == w - 1), arena.name() + ": zone 2 reaches the east edge");
            assertTrue(north.stream().anyMatch(c -> c.getY() == 0), arena.name() + ": zone 3 reaches the north edge");
            assertTrue(south.stream().anyMatch(c -> c.getY() == h - 1), arena.name() + ": zone 4 reaches the south edge");
            // the middle of each edge band, not only a corner: an entrance is a side of the arena
            assertTrue(north.stream().anyMatch(c -> c.getX() == w / 2), arena.name() + ": zone 3 spans the north edge");
            assertTrue(south.stream().anyMatch(c -> c.getX() == w / 2), arena.name() + ": zone 4 spans the south edge");
            assertTrue(west.stream().anyMatch(c -> c.getY() == h / 2), arena.name() + ": zone 1 spans the west edge");
            assertTrue(east.stream().anyMatch(c -> c.getY() == h / 2), arena.name() + ": zone 2 spans the east edge");
            String[] names = { "west", "east", "north", "south" };
            for (int i = 0; i < 4; i++) {
                for (int j = i + 1; j < 4; j++) {
                    assertTrue(walkable(board, four.get(i), four.get(j)),
                          arena.name() + ": no walking route from the " + names[i] + " entrance to the " + names[j]);
                }
            }
        }
    }

    @Test
    void everyGeneratedBoardsMapEntryNamesItsFourEntrances() throws Exception {
        JsonNode map = new ObjectMapper().readTree(S7ArenaBoards.mapJson(STOCK));
        for (JsonNode arena : map.get("arenas")) {
            if (!"generated".equals(arena.get("source").asText())) {
                continue;
            }
            String key = arena.get("key").asText();
            JsonNode start = arena.get("start");
            assertEquals("entrances", start.get("rule").asText(), key);
            List<String> edges = new ArrayList<>();
            start.get("entrances").forEach(e -> edges.add(e.get("edge").asText()));
            assertTrue(edges.containsAll(List.of("west", "east", "north", "south")), key + ": " + edges);
            assertEquals(List.of(3, 4), List.of(arena.get("northSouthZones").get(0).asInt(),
                  arena.get("northSouthZones").get(1).asInt()), key);
            if (!arena.get("multiFormat").asBoolean()) {
                assertEquals(List.of("west", "east", "north", "south"), edges, key + ": a melee goes round all four");
                assertEquals(4, arena.get("ffaZones").size(), key);
                assertTrue(arena.get("zones").get(2).get("label").asText().startsWith("North "), key);
                assertTrue(arena.get("zones").get(3).get("label").asText().startsWith("South "), key);
            }
        }
    }

    @Test
    void classOneBoardsMixJumpFeaturesWithGroundRoutes() {
        for (S7ArenaBoards.Arena arena : generated().stream().filter(a -> a.arenaClass() == 1).toList()) {
            Board board = S7ArenaBoards.toBoard(arena, S7ArenaBoards.paint(arena));
            int jumpFeatures = 0;
            for (int x = 0; x < board.getWidth(); x++) {
                for (int y = 0; y < board.getHeight(); y++) {
                    Hex hex = board.getHex(x, y);
                    boolean drop = false;
                    for (int dir = 0; dir < 6; dir++) {
                        Hex next = board.getHexInDir(x, y, dir);
                        drop |= (next != null) && (Math.abs(next.getLevel() - hex.getLevel()) >= 3);
                    }
                    if (hex.containsTerrain(Terrains.BUILDING) || (hex.depth() >= 2) || drop) {
                        jumpFeatures++;
                    }
                }
            }
            assertTrue(jumpFeatures >= 10, arena.name() + " has only " + jumpFeatures + " jump features");
            // and a ground route regardless (checked for every board above)
            assertTrue(walkable(board, board.getCustomDeploymentZone(1), board.getCustomDeploymentZone(2)));
        }
    }

    @Test
    void theFilesOnDiskAreWhatTheGeneratorWrites() throws Exception {
        for (S7ArenaBoards.Arena arena : generated()) {
            File file = new File(OUT, arena.board());
            assertTrue(file.isFile(), "missing " + file + " (run generateS7ArenaBoards)");
            if (S7ArenaBoards.handEdited(file)) {
                continue;
            }
            String expected = S7ArenaBoards.boardText(arena, S7ArenaBoards.toBoard(arena, S7ArenaBoards.paint(arena)));
            assertEquals(expected, Files.readString(file.toPath()), arena.name() + " is stale: regenerate it");
        }
        assertEquals(S7ArenaBoards.mapJson(STOCK), Files.readString(new File(OUT, S7ArenaBoards.MAP_FILE).toPath()));
    }

    @Test
    void theMapPointsEveryArenaAtABoardTheEngineFinds() throws Exception {
        JsonNode map = new ObjectMapper().readTree(new File(OUT, S7ArenaBoards.MAP_FILE));
        assertEquals(S7ArenaBoards.MAP_VERSION, map.get("version").asText());
        assertEquals(25, map.get("arenas").size());
        for (JsonNode arena : map.get("arenas")) {
            List<String> files = new ArrayList<>();
            if (arena.get("boardTiles").isNull()) {
                files.add(arena.get("board").asText());
            } else {
                arena.get("boardTiles").get("boards").forEach(tile -> files.add(tile.asText()));
            }
            for (String file : files) {
                // the stock packs live in data/boards; ours is staged there too (stageS7Boards)
                assertTrue(new File(STOCK, file).isFile(), arena.get("key").asText() + ": " + file);
            }
        }
        JsonNode defiance = map.get("arenas").get(24);
        assertEquals("defiance-arena", defiance.get("key").asText());
        assertEquals(8, defiance.get("zones").size());
        assertEquals(8, defiance.get("ffaZones").size());
        assertEquals(List.of(1, 2), List.of(defiance.get("teamZones").get(0).asInt(),
              defiance.get("teamZones").get(1).asInt()));
    }

    @Test
    void aHandEditedBoardIsKept() throws Exception {
        File dir = Files.createTempDirectory("s7-boards").toFile();
        S7ArenaBoards.main(new String[] { "--out", dir.getPath(), "--stock", STOCK.getPath(), "piers" });
        File piers = new File(dir, S7ArenaBoards.arena("piers").board());
        String edited = Files.readString(piers.toPath()).replace(S7ArenaBoards.GENERATED, S7ArenaBoards.HAND_EDITED)
              + "# a hand edit\n";
        Files.writeString(piers.toPath(), edited);
        S7ArenaBoards.main(new String[] { "--out", dir.getPath(), "--stock", STOCK.getPath(), "piers" });
        assertEquals(edited, Files.readString(piers.toPath()));
        S7ArenaBoards.main(new String[] { "--out", dir.getPath(), "--stock", STOCK.getPath(), "--force", "piers" });
        assertFalse(Files.readString(piers.toPath()).contains("# a hand edit"));
    }

    @Test
    void theTrainingPoolIsTheStockSolarisBoardsNoArenaUses() throws Exception {
        List<S7TrainingMaps.TrainingMap> maps = S7TrainingMaps.catalogue(STOCK);
        assertEquals(S7TrainingMaps.json(maps), Files.readString(new File(OUT, S7TrainingMaps.FILE).toPath()));
        assertEquals(16, maps.stream().filter(m -> m.board().startsWith(S7TrainingMaps.VICTOR_MORSON)).count());
        Set<String> arenaBoards = new HashSet<>();
        S7ArenaBoards.ARENAS.forEach(a -> {
            arenaBoards.add(a.board());
            arenaBoards.addAll(a.tiles());
        });
        // the Reaches venues keep their stock boards too
        arenaBoards.addAll(List.of("Solaris VII Maps/16x17 Hartford Gardens.board",
              "Solaris VII Maps/16x17 Scrapyard (Water).board", "Solaris VII Maps/16x17 Scrapyard (Lava).board",
              "solaris/14x17 ThePool.board", "solaris/16x17 TheMudPit.board", "solaris/16x17 KingoftheHill.board"));
        for (S7TrainingMaps.TrainingMap map : maps) {
            assertFalse(arenaBoards.contains(map.board()), map.board() + " is an arena's board");
            assertTrue(new File(STOCK, map.board()).isFile(), map.board());
            assertTrue(map.blurb().startsWith(map.width() + "×" + map.height()), map.blurb());
        }
        assertTrue(maps.stream().anyMatch(m -> m.name().equals("The Maze")));
        assertTrue(maps.stream().anyMatch(m -> m.name().equals("Swamp Fever")));
    }

    /** A 'Mech can stand here: no building, no deep water (unless bridged), nothing lethal. */
    static boolean standable(Hex hex) {
        return !hex.containsTerrain(Terrains.BUILDING) && !hex.containsTerrain(Terrains.FUEL_TANK)
              && ((hex.depth() < 2) || hex.containsTerrain(Terrains.BRIDGE))
              && (hex.terrainLevel(Terrains.MAGMA) < 2);
    }

    /**
     * A walking route: through standable hexes, up or down at most two levels a hex (a bridge deck counts as its
     * elevation, entered only through its exits).
     */
    static boolean walkable(Board board, Set<Coords> from, Set<Coords> to) {
        Deque<Coords> open = new ArrayDeque<>(from);
        Set<Coords> seen = new HashSet<>(from);
        while (!open.isEmpty()) {
            Coords here = open.pop();
            if (to.contains(here)) {
                return true;
            }
            Hex hex = board.getHex(here);
            for (int dir = 0; dir < 6; dir++) {
                Coords next = here.translated(dir);
                Hex nextHex = board.getHex(next);
                if ((nextHex == null) || seen.contains(next) || !standable(nextHex)) {
                    continue;
                }
                if (nextHex.containsTerrain(Terrains.BRIDGE) && !nextHex.containsTerrainExit(Terrains.BRIDGE,
                      (dir + 3) % 6)) {
                    continue;
                }
                if (hex.containsTerrain(Terrains.BRIDGE) && !hex.containsTerrainExit(Terrains.BRIDGE, dir)) {
                    continue;
                }
                if (Math.abs(surface(nextHex) - surface(hex)) > 2) {
                    continue;
                }
                seen.add(next);
                open.add(next);
            }
        }
        return false;
    }

    /** Where a walker stands: a bridge deck's top, else the ground. */
    static int surface(Hex hex) {
        return hex.containsTerrain(Terrains.BRIDGE) ? (hex.getLevel() + hex.terrainLevel(Terrains.BRIDGE_ELEV))
              : hex.getLevel();
    }
}
