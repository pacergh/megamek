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
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import megamek.common.Hex;
import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.units.Terrain;
import megamek.common.units.Terrains;

/**
 * Ishiyama, Kobe's main arena, as the canon describes it: a secret, variable, multi-level tunnel-and-cavern arena
 * whose 'Mechs are transported to random locations, with no known layout (Solaris VII Player's Book p.54). A MegaMek
 * board can't change during a fight, so the model is:
 *
 * <ul>
 *   <li><b>A random layout per bout.</b> The board is assembled from the Ishiyama tile set (the stock
 *   {@code solaris/10x10 Ishiyama*} caverns, whose names give their open edges: N, E, S, W) at random for each
 *   scheduled fight, 2x2: each corner takes a tile open towards the other three, so the caverns join up. The draw is
 *   seeded by the bout's id, so a fight is the same if it is relaunched, and two fights differ. The layout is fixed
 *   once the bout starts (the engine's board is set before anyone can see or play it).</li>
 *   <li><b>Random deployment.</b> Every combatant starts at a random open cavern hex of their own (a one-hex-radius
 *   deployment zone painted for them, apart from the others), not at the west/east entrances. Ishiyama's hazards are
 *   the engine's own (its water, the impassable rock; mines already exist for more).</li>
 * </ul>
 */
public final class S7Ishiyama {

    /** A tile of the set: its open edges and number. */
    static final Pattern TILE = Pattern.compile("solaris/10x10 Ishiyama([NESW]+)(\\d\\d)\\.board");
    static final int COLS = 2;
    static final int ROWS = 2;
    /** What each corner of the 2x2 must be open towards (top-left, top-right, bottom-left, bottom-right). */
    static final List<String> NEEDS = List.of("ES", "SW", "NE", "NW");
    /** How far apart (in hexes) the random starts are kept, when the caverns allow it. */
    static final int SPREAD = 5;

    private S7Ishiyama() {}

    /** Whether this bout is at Ishiyama: its board is one of the Ishiyama tiles (its first, for a tiled bout). */
    public static boolean isIshiyama(S7ScenarioInput input) {
        return (input.board() != null) && TILE.matcher(input.board().replace('\\', '/')).matches();
    }

    /** The bout's seed: from its id, so a fight is reproducible and two fights differ. */
    static long seed(String boutId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(boutId.getBytes(StandardCharsets.UTF_8));
            long seed = 0;
            for (int i = 0; i < 8; i++) {
                seed = (seed << 8) | (digest[i] & 0xff);
            }
            return seed;
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The Ishiyama tile set in the boards directory: every 10x10 Ishiyama cavern, by path, sorted. */
    public static List<String> tileSet(File boardsDir) {
        File[] files = new File(boardsDir, "solaris").listFiles();
        List<String> tiles = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                String path = "solaris/" + f.getName();
                if (TILE.matcher(path).matches()) {
                    tiles.add(path);
                }
            }
        }
        tiles.sort(null);
        return tiles;
    }

    static String edges(String tile) {
        Matcher m = TILE.matcher(tile);
        if (!m.matches()) {
            throw new IllegalArgumentException("Not an Ishiyama tile: " + tile);
        }
        return m.group(1);
    }

    /**
     * The bout's layout: four tiles, top-left to bottom-right, each open towards its neighbours, all different when
     * the set allows. Deterministic in the bout id.
     */
    public static List<String> layout(String boutId, List<String> tileSet) {
        Random random = new Random(seed(boutId));
        List<String> chosen = new ArrayList<>();
        for (String need : NEEDS) {
            List<String> fits = tileSet.stream()
                  .filter(t -> need.chars().allMatch(ch -> edges(t).indexOf(ch) >= 0))
                  .filter(t -> !chosen.contains(t))
                  .toList();
            if (fits.isEmpty()) {
                throw new IllegalStateException("No Ishiyama tile open towards " + need + " in " + tileSet.size());
            }
            chosen.add(fits.get(random.nextInt(fits.size())));
        }
        return chosen;
    }

    /**
     * Gives every combatant its own random start: an open cavern hex (no rock, water or building), kept {@link #SPREAD}
     * hexes from the others where the caverns allow, painted as a one-hex-radius deployment zone (zones 1-31, one per
     * combatant) that the player starts in.
     *
     * @return one line per combatant for the log
     */
    public static List<String> scatter(Game game, Board board, S7ScenarioInput input) {
        Random random = new Random(seed(input.boutId()) ^ 0x5eed5eedL);
        List<Coords> open = new ArrayList<>();
        for (int y = 0; y < board.getHeight(); y++) {
            for (int x = 0; x < board.getWidth(); x++) {
                if (standable(board.getHex(x, y))) {
                    open.add(new Coords(x, y));
                }
            }
        }
        List<S7ScenarioInput.Seat> seats = input.seats();
        if (seats.size() > Board.MAX_DEPLOYMENT_ZONE_NUMBER) {
            throw new IllegalArgumentException("Ishiyama seats at most " + Board.MAX_DEPLOYMENT_ZONE_NUMBER);
        }
        List<Coords> starts = new ArrayList<>();
        for (int spread = SPREAD; (starts.size() < seats.size()) && (spread >= 0); spread--) {
            starts.clear();
            List<Coords> pool = new ArrayList<>(open);
            java.util.Collections.shuffle(pool, random);
            for (Coords c : pool) {
                int keep = spread;
                if (starts.stream().allMatch(s -> s.distance(c) >= keep)) {
                    starts.add(c);
                    if (starts.size() == seats.size()) {
                        break;
                    }
                }
            }
        }
        if (starts.size() < seats.size()) {
            throw new IllegalStateException("Ishiyama's caverns have room for " + starts.size() + " starts, not "
                  + seats.size());
        }
        List<String> lines = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            int zone = i + 1;
            Coords centre = starts.get(i);
            int hexes = 0;
            for (Coords c : ring(centre)) {
                if (board.contains(c) && standable(board.getHex(c))) {
                    paintZone(board.getHex(c), zone);
                    hexes++;
                }
            }
            Player player = S7Boards.playerOf(game, seats.get(i).combatant());
            player.setStartingPos(Board.encodeCustomDeploymentZoneID(zone));
            lines.add(String.format("%s starts at random: zone %d round %s (%d hexes)", player.getName(), zone,
                  centre.getBoardNum(), hexes));
        }
        return lines;
    }

    static List<Coords> ring(Coords centre) {
        List<Coords> area = new ArrayList<>(List.of(centre));
        for (int dir = 0; dir < 6; dir++) {
            area.add(centre.translated(dir));
        }
        return area;
    }

    /** An open cavern floor hex: no rock, no water, no building, not up a wall. */
    static boolean standable(Hex hex) {
        return (hex != null) && !hex.containsTerrain(Terrains.IMPASSABLE) && !hex.containsTerrain(Terrains.WATER)
              && !hex.containsTerrain(Terrains.BUILDING) && !hex.containsTerrain(Terrains.MAGMA)
              && (hex.getLevel() < 10);
    }

    private static void paintZone(Hex hex, int zone) {
        Terrain existing = hex.getTerrain(Terrains.DEPLOYMENT_ZONE);
        int mask = ((existing == null) ? 0 : existing.getExits()) | (1 << (zone - 1));
        hex.addTerrain(new Terrain(Terrains.DEPLOYMENT_ZONE, 1, true, mask));
    }

    /** For the log: the tiles by corner. */
    static String describe(List<String> tiles) {
        return Arrays.toString(tiles.stream().map(t -> t.substring(t.lastIndexOf(' ') + 1, t.length() - 6)).toArray());
    }

    static final Set<String> CORNERS = Set.of("top-left", "top-right", "bottom-left", "bottom-right");
}
