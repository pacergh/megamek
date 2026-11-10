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

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import jakarta.annotation.Nullable;
import megamek.common.Configuration;
import megamek.common.Hex;
import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.loaders.MapSettings;
import megamek.common.units.Entity;
import megamek.common.units.Terrain;
import megamek.common.units.Terrains;
import megamek.common.util.BoardUtilities;
import megamek.logging.MMLogger;

/**
 * Puts a campaign bout on its arena's board and its sides in their deployment zones. Runs on a freshly loaded game,
 * before the server publishes it (with {@link S7PilotLine}).
 *
 * <ul>
 *   <li><b>The board.</b> An {@code s7.scenario-input/3} document names its board (and, for a tiled arena such as
 *   Ishiyama, the tiles), and that board replaces whatever the scenario loaded: the document is the authority, so a
 *   bout at arena X plays on arena X's board. The file is looked up in MegaMek's boards directory, where the
 *   campaign's own pack ({@link S7ArenaBoards#PACK}) is installed beside the stock ones. A {@code /1} or {@code /2}
 *   document's board is its scenario's own map line (the same board), so it is left as loaded.</li>
 *   <li><b>The zones.</b> A {@code /3} side that names a {@code zone} deploys there: every player on the side gets the
 *   board's painted deployment zone as its starting position, so teams start apart and a multi-format arena seats
 *   each side in its own pen.</li>
 *   <li><b>The entrances</b> (E1 + E2, 2026-11-10; R3's west/east confirmed by John, design doc §10). Every other
 *   side, of any version, enters by its arena's rule ({@link #entry}): on the campaign's own boards through their four
 *   painted entrances (zone 1 west, 2 east, 3 north, 4 south) - a two-sided bout an opposite pair (west/east, or
 *   north/south when the bout's sides name those edges), a free-for-all round all four; on a main's stock board by the
 *   main's start rule (its opposite ends, or Steiner Stadium's ramps); on any other stock board along the map edges
 *   the same way - whatever edge the scenario's MMS named.</li>
 *   <li><b>Ishiyama</b> ({@link S7Ishiyama}): a random layout of its cavern tiles for each bout, and every combatant at
 *   a random start of its own.</li>
 * </ul>
 */
public final class S7Boards {
    private static final MMLogger LOGGER = MMLogger.create(S7Boards.class);

    private S7Boards() {}

    /** A board path inside MegaMek's boards directory (refusing absolute paths and "..", as the manager does). */
    static File resolve(String path) {
        String clean = path.replace('\\', '/');
        if (clean.startsWith("/") || List.of(clean.split("/")).contains("..")) {
            throw new IllegalArgumentException("Not a board path inside the boards directory: " + path);
        }
        File file = new File(Configuration.boardsDir(), clean);
        if (!file.isFile()) {
            throw new IllegalArgumentException("Board file not found: " + file);
        }
        return file;
    }

    /** Loads a document's board: its one file, or its tiles assembled the way MMS assembles them. */
    public static Board load(S7ScenarioInput input) {
        if (input.boardTiles() == null) {
            Board board = new Board();
            board.load(resolve(input.board()));
            return board;
        }
        return assemble(input.boardTiles().boards(), input.boardTiles().cols());
    }

    /**
     * @return what was done, for the log: the board, then one line per side placed in a zone
     * @throws IllegalArgumentException when a {@code /3} document's board file is missing
     */
    public static List<String> apply(Game game, S7ScenarioInput input) {
        List<String> applied = new ArrayList<>();
        boolean ishiyama = S7Ishiyama.isIshiyama(input);
        Board board;
        if (ishiyama || input.isMultiUnit()) {
            List<String> tiles = ishiyama ? S7Ishiyama.layout(input.boutId(),
                  S7Ishiyama.tileSet(Configuration.boardsDir())) : null;
            board = ishiyama ? assemble(tiles, S7Ishiyama.COLS) : load(input);
            Board previous = game.getBoard(0);
            board.setBoardId(0);
            board.setMapName(ishiyama ? "Ishiyama (" + S7Ishiyama.describe(tiles) + ")" : input.board());
            if (ishiyama) {
                // Before the board is anyone's: every combatant's random start is painted into it.
                applied.add(String.format("Ishiyama: this bout's layout %s (%dx%d, random per bout; Player's Book "
                      + "p.54)", S7Ishiyama.describe(tiles), board.getWidth(), board.getHeight()));
                applied.addAll(S7Ishiyama.scatter(game, board, input));
            } else {
                applied.add(String.format("board %s (%dx%d)%s%s", input.board(), board.getWidth(), board.getHeight(),
                      (input.boardTiles() == null) ? "" : (", " + input.boardTiles().boards().size() + " tiles"),
                      ((previous != null) && ((previous.getWidth() != board.getWidth())
                            || (previous.getHeight() != board.getHeight()))) ? ", replacing the scenario's map" : ""));
            }
            game.setBoard(0, board);
            if (ishiyama) {
                return applied;
            }
        } else {
            board = game.getBoard(0);
        }
        S7ArenaBoards.Arena arena = S7ArenaBoards.byBoard(input.board());
        boolean ours = (input.board() != null) && input.board().replace('\\', '/').startsWith(S7ArenaBoards.PACK + "/");
        List<S7ScenarioInput.Side> sides = input.sides();
        boolean northSouth = northSouth(input);
        S7ArenaBoards.Start main = ((arena != null) && !arena.generated()) ? S7ArenaBoards.start(arena) : null;
        if ((main != null) && (main.rule() == S7ArenaBoards.StartRule.RAMPS)) {
            applied.addAll(paintRamps(board, main));
        }
        for (int i = 0; i < sides.size(); i++) {
            S7ScenarioInput.Side side = sides.get(i);
            Entry entry = entry(board, i, sides.size(), side.zone(), ours, arena, main, northSouth);
            if ((side.zone() != null) && (entry.zone() != side.zone())) {
                LOGGER.warn("Side {}: the board has no deployment zone {}; it enters from {}", side.side().toUpperCase(),
                      side.zone(), entry.where());
            }
            List<String> players = new ArrayList<>();
            for (S7ScenarioInput.Combatant combatant : side.units()) {
                Player player = playerOf(game, combatant);
                player.setStartingPos(entry.startingPos());
                players.add(player.getName());
            }
            applied.add(String.format("side %s from %s%s: %s", side.side().toUpperCase(), entry.where(),
                  (entry.zone() > 0) ? " (" + board.getCustomDeploymentZone(entry.zone()).size() + " hexes)" : "",
                  String.join(", ", players)));
        }
        return applied;
    }

    /** How far from a ramp's mouth its deployment zone reaches (hexes). */
    static final int RAMP_REACH = 2;

    /**
     * E2: a main entered by ramps (Steiner Stadium, Player's Book p.60) gets each ramp painted as a deployment zone at
     * load: every hex a 'Mech can stand on within {@link #RAMP_REACH} of the ramp's mouth (no wall, no pop-up obstacle,
     * no water or building). The stock board's file is untouched; only this bout's copy carries the zones.
     */
    @SuppressWarnings("removal")
    static List<String> paintRamps(Board board, S7ArenaBoards.Start main) {
        List<String> lines = new ArrayList<>();
        for (S7ArenaBoards.Entrance e : main.entrances()) {
            if ((e.zone() == null) || (e.mouth() == null)) {
                continue;
            }
            int hexes = 0;
            for (int x = 0; x < board.getWidth(); x++) {
                for (int y = 0; y < board.getHeight(); y++) {
                    Coords c = new Coords(x, y);
                    Hex hex = board.getHex(c);
                    if ((c.distance(e.mouth()) <= RAMP_REACH) && rampStandable(hex)) {
                        Terrain existing = hex.getTerrain(Terrains.DEPLOYMENT_ZONE);
                        int mask = ((existing == null) ? 0 : existing.getExits()) | (1 << (e.zone() - 1));
                        hex.addTerrain(new Terrain(Terrains.DEPLOYMENT_ZONE, 1, true, mask));
                        hexes++;
                    }
                }
            }
            lines.add(String.format("%s: zone %d round hex %s (%d hexes)", e.label(), e.zone(),
                  e.mouth().getBoardNum(), hexes));
        }
        board.resetDeploymentZones();
        return lines;
    }

    /** A ramp hex a 'Mech can start on: not the stadium wall, not a pop-up obstacle, no water or building. */
    static boolean rampStandable(@Nullable Hex hex) {
        return (hex != null) && !hex.containsTerrain(Terrains.IMPASSABLE) && !hex.containsTerrain(Terrains.WATER)
              && !hex.containsTerrain(Terrains.BUILDING) && !hex.containsTerrain(Terrains.SOLARIS_ELEVATOR);
    }

    /** Where one side comes in: the zone it starts in (0 for a map edge), the starting position, a log line. */
    record Entry(int zone, int startingPos, String where) {}

    /** The engine's starting position for a map edge. */
    static int edgePosition(String edge) {
        return switch (edge) {
            case "west" -> Board.START_W;
            case "east" -> Board.START_E;
            case "north" -> Board.START_N;
            case "south" -> Board.START_S;
            default -> throw new IllegalArgumentException("Not a map edge: " + edge);
        };
    }

    static Entry zoneEntry(int zone, String where) {
        return new Entry(zone, Board.encodeCustomDeploymentZoneID(zone), where + " (zone " + zone + ")");
    }

    static Entry edgeEntry(String edge) {
        return new Entry(0, edgePosition(edge), "the " + edge + " edge");
    }

    /**
     * Whether a two-sided bout asks for the north/south pair of entrances instead of the west/east default (E1,
     * configurable): its sides name the north and south edges ({@code deploy} N and S, the manager's
     * {@code MEGAMEK_DUEL_ENTRANCES=north-south}). A {@code /1} document predates the entrances, so it stays west/east.
     */
    static boolean northSouth(S7ScenarioInput input) {
        List<S7ScenarioInput.Side> sides = input.sides();
        return !input.isV1() && (sides.size() == 2) && "N".equals(sides.get(0).deploy())
              && "S".equals(sides.get(1).deploy());
    }

    /**
     * Side {@code i} of {@code count}'s way in (E1 + E2, 2026-11-10):
     * <ul>
     *   <li>a zone the side names, when the board has it, wins;</li>
     *   <li>on our boards, the painted entrances: a two-sided bout (1v1 or team) an opposite pair - west (zone 1) and
     *   east (2), or north (3) and south (4) when the bout asks - and a free-for-all round all four in turn (W, E, N,
     *   S; Defiance its pens, then its gates);</li>
     *   <li>on a main's stock board, the main's own start rule ({@link S7ArenaBoards#start}): its entrances in side
     *   order (a two-sided bout the first two, its opposite ends; a melee's extra sides the remaining edges);</li>
     *   <li>on any other stock board (a Reaches venue, a training map), the map edges the same way: west and east (or
     *   north and south), a free-for-all round all four.</li>
     * </ul>
     */
    static Entry entry(Board board, int i, int count, @Nullable Integer named, boolean ours,
          @Nullable S7ArenaBoards.Arena arena, @Nullable S7ArenaBoards.Start main, boolean northSouth) {
        if ((named != null) && !board.getCustomDeploymentZone(named).isEmpty()) {
            return zoneEntry(named, "zone " + named);
        }
        boolean ffa = count > 2;
        if (ours) {
            List<Integer> order = ffa ? (((arena != null) && arena.multiFormat()) ? S7ArenaBoards.DEFIANCE_FFA_ZONES
                  : S7ArenaBoards.FOUR_SIDED_FFA_ZONES)
                  : (northSouth ? List.of(S7ArenaBoards.NORTH, S7ArenaBoards.SOUTH)
                        : List.of(S7ArenaBoards.WEST, S7ArenaBoards.EAST));
            int zone = order.get(i % order.size());
            if (!board.getCustomDeploymentZone(zone).isEmpty()) {
                return zoneEntry(zone, "the " + S7ArenaBoards.EDGES.get(zone) + " entrance");
            }
        }
        if ((main != null) && !main.entrances().isEmpty()) {
            S7ArenaBoards.Entrance e = main.entrances().get(i % main.entrances().size());
            if (e.zone() != null) {
                return zoneEntry(e.zone(), e.label());
            }
            return new Entry(0, edgePosition(e.edge()), e.label() + " (the " + e.edge() + " edge)");
        }
        List<String> edges = ffa ? List.of("west", "east", "north", "south")
              : (northSouth ? List.of("north", "south") : List.of("west", "east"));
        return edgeEntry(edges.get(i % edges.size()));
    }

    /** Tiles assembled the way MMS assembles them, {@code cols} wide. */
    static Board assemble(List<String> paths, int cols) {
        List<Board> tiles = new ArrayList<>();
        for (String path : paths) {
            Board tile = new Board();
            tile.load(resolve(path));
            tiles.add(tile);
        }
        int rows = tiles.size() / cols;
        return BoardUtilities.combine(tiles.getFirst().getWidth(), tiles.getFirst().getHeight(), cols, rows,
              tiles.toArray(new Board[0]), MapSettings.MEDIUM_GROUND);
    }

    /** The player a combatant's unit belongs to (its faction, as MMS made it). */
    static Player playerOf(Game game, S7ScenarioInput.Combatant combatant) {
        Entity entity = game.getEntity(combatant.unit().externalId());
        if (entity == null) {
            throw new IllegalArgumentException("Unit " + combatant.unit().externalId() + " (" + combatant.faction()
                  + ") is not in the scenario");
        }
        Player player = game.getPlayer(entity.getOwnerId());
        if (player == null) {
            throw new IllegalArgumentException("Unit " + entity.getId() + " has no player");
        }
        return player;
    }
}
