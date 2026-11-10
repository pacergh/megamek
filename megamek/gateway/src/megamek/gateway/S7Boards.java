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
 *   each side in its own pen. A zone the board does not have is ignored with a warning (the side keeps its edge).</li>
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
        List<Board> tiles = new ArrayList<>();
        for (String path : input.boardTiles().boards()) {
            Board tile = new Board();
            tile.load(resolve(path));
            tiles.add(tile);
        }
        int cols = input.boardTiles().cols();
        int rows = tiles.size() / cols;
        return BoardUtilities.combine(tiles.getFirst().getWidth(), tiles.getFirst().getHeight(), cols, rows,
              tiles.toArray(new Board[0]), MapSettings.MEDIUM_GROUND);
    }

    /**
     * @return what was done, for the log: the board, then one line per side placed in a zone
     * @throws IllegalArgumentException when a {@code /3} document's board file is missing
     */
    public static List<String> apply(Game game, S7ScenarioInput input) {
        List<String> applied = new ArrayList<>();
        if (!input.isMultiUnit()) {
            return applied;
        }
        Board board = load(input);
        Board previous = game.getBoard(0);
        board.setBoardId(0);
        board.setMapName(input.board());
        game.setBoard(0, board);
        applied.add(String.format("board %s (%dx%d)%s%s", input.board(), board.getWidth(), board.getHeight(),
              (input.boardTiles() == null) ? "" : (", " + input.boardTiles().boards().size() + " tiles"),
              ((previous != null) && ((previous.getWidth() != board.getWidth())
                    || (previous.getHeight() != board.getHeight()))) ? ", replacing the scenario's map" : ""));
        for (S7ScenarioInput.Side side : input.sides()) {
            if (side.zone() == null) {
                continue;
            }
            Set<Coords> hexes = board.getCustomDeploymentZone(side.zone());
            if (hexes.isEmpty()) {
                LOGGER.warn("Side {}: the board has no deployment zone {}; it deploys on its edge {}",
                      side.side().toUpperCase(), side.zone(), side.deploy());
                continue;
            }
            int startingPos = Board.encodeCustomDeploymentZoneID(side.zone());
            List<String> players = new ArrayList<>();
            for (S7ScenarioInput.Combatant combatant : side.units()) {
                Player player = playerOf(game, combatant);
                player.setStartingPos(startingPos);
                players.add(player.getName());
            }
            applied.add(String.format("side %s in zone %d (%d hexes): %s", side.side().toUpperCase(), side.zone(),
                  hexes.size(), String.join(", ", players)));
        }
        return applied;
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
