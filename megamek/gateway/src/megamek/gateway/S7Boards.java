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
import java.util.Set;

import megamek.common.Configuration;
import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.loaders.MapSettings;
import megamek.common.units.Entity;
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
 *   <li><b>The entrances: west and east</b> (confirmed by John 2026-11-10, design doc §10). Every other side, of any
 *   version, enters from the west (side A, and every odd-numbered side of a free-for-all: a, c, e, ...) or the east
 *   (b, d, f, ...): on the campaign's own boards through their painted entrances (zone 1 west, zone 2 east), on a stock
 *   board (a district's main, a Reaches venue) along that map edge, whatever edge the scenario named.</li>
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
        boolean ours = (input.board() != null) && input.board().replace('\\', '/').startsWith(S7ArenaBoards.PACK + "/");
        List<S7ScenarioInput.Side> sides = input.sides();
        for (int i = 0; i < sides.size(); i++) {
            S7ScenarioInput.Side side = sides.get(i);
            boolean west = (i % 2) == 0;
            int zone = 0;
            String where;
            if ((side.zone() != null) && !board.getCustomDeploymentZone(side.zone()).isEmpty()) {
                zone = side.zone();
                where = "zone " + zone;
            } else if (ours && !board.getCustomDeploymentZone(west ? 1 : 2).isEmpty()) {
                zone = west ? 1 : 2;
                where = (west ? "the west" : "the east") + " entrance (zone " + zone + ")";
            } else {
                if (side.zone() != null) {
                    LOGGER.warn("Side {}: the board has no deployment zone {}; it enters from the {}",
                          side.side().toUpperCase(), side.zone(), west ? "west" : "east");
                }
                where = (west ? "the west" : "the east") + " edge";
            }
            int startingPos = (zone > 0) ? Board.encodeCustomDeploymentZoneID(zone)
                  : (west ? Board.START_W : Board.START_E);
            List<String> players = new ArrayList<>();
            for (S7ScenarioInput.Combatant combatant : side.units()) {
                Player player = playerOf(game, combatant);
                player.setStartingPos(startingPos);
                players.add(player.getName());
            }
            applied.add(String.format("side %s from %s%s: %s", side.side().toUpperCase(), where,
                  (zone > 0) ? " (" + board.getCustomDeploymentZone(zone).size() + " hexes)" : "",
                  String.join(", ", players)));
        }
        return applied;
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
