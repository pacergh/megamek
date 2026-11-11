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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;

import jakarta.annotation.Nullable;
import megamek.common.Hex;
import megamek.common.board.Board;
import megamek.common.board.Coords;

/**
 * The Solaris VII campaign's own arena boards: a first-pass, themed board for each of the twenty Solaris City arenas
 * that are not a district's canonical main (Classes 1-4, design doc §10), generated from its theme and class with the
 * engine's own terrain palette, plus the arena-to-board map the campaign manager reads (the five mains on their
 * canonical stock boards). Run {@link #main} (Gradle: {@code generateS7ArenaBoards}) to (re)write them under
 * {@code gateway/boards/}.
 *
 * <p>Every board here is original data drawn by this generator, not derived from any MegaMek Data board; the stock
 * boards are only referenced by path. A board is easy to re-cut: change its painter or seed and regenerate it, or
 * hand-edit the file in the board editor and change its header line {@code # s7-generated:} to
 * {@code # s7-hand-edited:}, after which the generator leaves it alone (unless {@code --force}).</p>
 *
 * <p>Sizes by class (Class 1 16x17, 2 22x19, 3 26x21, 4 30x21, Defiance Arena 36x25), the terrain mix of every theme
 * and the seeds are {@code [canon — confirmed 2026-11-10]} (design doc §10). Every board has four entrances (E1,
 * 2026-11-10): zone 1 on the west edge, 2 on the east, 3 on the north, 4 on the south; a two-sided bout enters through
 * an opposite pair (west/east by default), a free-for-all round all four. Defiance keeps its eight zones (its four
 * gates, the same numbers, and four corner pens).
 * Class 1 boards mix jump features with ground routes: every jump shortcut has a walkable, if longer or more exposed,
 * way round (a ramp, a bridge, an alley).</p>
 */
public final class S7ArenaBoards {

    /** Where the generated boards live: a board pack of our own, beside MegaMek's stock packs. */
    public static final String PACK = "Solaris VII Arenas";

    /** The arena-to-board map's file name and version. */
    public static final String MAP_FILE = "arena-boards.json";
    public static final String MAP_VERSION = "s7.arena-boards/3";

    /** The header line that marks a board this generator may rewrite; hand-edited boards say {@link #HAND_EDITED}. */
    static final String GENERATED = "# s7-generated: ";
    static final String HAND_EDITED = "# s7-hand-edited: ";

    static final String FLAG = "[canon — confirmed 2026-11-10]";

    /** How deep the north and south entrance bands are (rows): the boards are taller than wide only at Class 1. */
    static final int NORTH_SOUTH_DEPTH = 2;

    /** The four entrances' zones: 1 west, 2 east, 3 north, 4 south (E1, 2026-11-10). */
    public static final int WEST = 1;
    public static final int EAST = 2;
    public static final int NORTH = 3;
    public static final int SOUTH = 4;

    /** A free-for-all's entrances on a four-sided board, in side order: opposite pairs first (W, E, then N, S). */
    public static final List<Integer> FOUR_SIDED_FFA_ZONES = List.of(WEST, EAST, NORTH, SOUTH);

    /** [canon — confirmed 2026-11-10] Board size by class: Class 1 small and tight, 2-3 mid to large, 4 large. */
    static final Map<Integer, int[]> SIZE_BY_CLASS = Map.of(1, new int[] { 16, 17 }, 2, new int[] { 22, 19 }, 3,
          new int[] { 26, 21 }, 4, new int[] { 30, 21 });

    /** [canon — confirmed 2026-11-10] Defiance Arena: the multi-format coliseum, larger than any Class 4. */
    static final int[] DEFIANCE_SIZE = { 36, 25 };

    private S7ArenaBoards() {}

    // -----------------------------------------------------------------------------------------------------------------
    // The roster: design doc §10, five per House district
    // -----------------------------------------------------------------------------------------------------------------

    /** A deployment zone painted on a board. */
    public record Zone(int id, String label) {}

    /**
     * One of the 25 arenas. {@code key} is the arena's key in the campaign manager's roster (data shared over the
     * contract, nothing more). A main has a {@code stock} board path (and {@code tiles}, for a tiled one); a
     * generated arena has a {@code painter}.
     */
    public record Arena(String key, String name, String district, int arenaClass, String theme, boolean multiFormat,
          String stock, List<String> tiles, int tileCols, long seed, Consumer<Canvas> painter) {
        boolean generated() {
            return painter != null;
        }

        int width() {
            return multiFormat ? DEFIANCE_SIZE[0] : SIZE_BY_CLASS.get(arenaClass)[0];
        }

        int height() {
            return multiFormat ? DEFIANCE_SIZE[1] : SIZE_BY_CLASS.get(arenaClass)[1];
        }

        /** The board's path under MegaMek's boards directory. */
        public String board() {
            return generated() ? PACK + "/" + width() + "x" + height() + " " + name + ".board" : stock;
        }
    }

    static Arena main(String key, String name, String district, String theme, String stock) {
        return new Arena(key, name, district, 5, theme, false, stock, List.of(), 0, 0, null);
    }

    static Arena tiled(String key, String name, String district, String theme, int cols, String... tiles) {
        return new Arena(key, name, district, 5, theme, false, tiles[0], List.of(tiles), cols, 0, null);
    }

    static Arena own(String key, String name, String district, int arenaClass, String theme, long seed,
          Consumer<Canvas> painter) {
        return new Arena(key, name, district, arenaClass, theme, false, null, List.of(), 0, seed, painter);
    }

    /**
     * The 25 arenas in roster order. The mains keep their canonical stock boards: Ishiyama is four of the
     * {@code solaris/} pack's 10x10 cavern tiles, 2x2 (here a sample layout; each bout draws its own, {@link S7Ishiyama});
     * Davion
     * Arena is Boreal Reach (the pack's Davion arena); Steiner Stadium the 30x17 Coliseum (the larger main that fits).
     */
    public static final List<Arena> ARENAS = List.of(
          main("jungle", "The Jungle", "cathay", "dense terrain, ambush and concealment",
                "solaris/30x17 TheJungle.board"),
          own("celestial", "The Celestial", "cathay", 3,
                "grand plaza, long paved firing lanes, tower-base cover, central dais", 3101, S7ArenaBoards::celestial),
          own("ceres-bowl", "The Ceres Bowl", "cathay", 2,
                "clean municipal stadium, low walls + sunken floor, mixed cover", 3102, S7ArenaBoards::ceresBowl),
          own("piers", "The Piers", "cathay", 1,
                "pontoon platforms + houseboat roofs over water; jump leaps the channels, plank bridges + boardwalks "
                      + "link them for non-jumpers", 3103, S7ArenaBoards::piers),
          own("labyrinth", "The Labyrinth", "cathay", 4,
                "claustrophobic rubble-choked triad warren, blind corners, point-blank", 3104,
                S7ArenaBoards::labyrinth),
          main("davion-arena", "Davion Arena", "blackhills", "open, honourable, stand-up fight",
                "solaris/26x12 BorealReach.board"),
          own("achernar-yards", "Achernar Yards", "blackhills", 3,
                "dockside hardstands, gantry cranes, warehouse-wall cover + long lanes", 3201,
                S7ArenaBoards::achernarYards),
          own("highmount", "The Highmount", "blackhills", 1,
                "windswept mesa tiers + rooftops; jump scales the drops, switchback ramps + terraces carry ground "
                      + "movers between levels", 3202, S7ArenaBoards::highmount),
          own("sortek", "The Sortek", "blackhills", 2, "dense commercial core, office blocks, plazas, transit cuts",
                3203, S7ArenaBoards::sortek),
          own("guzman-grounds", "Guzman Grounds", "blackhills", 4, "flat rubble-strewn slum clearing, bare killing "
                + "floor", 3204, S7ArenaBoards::guzmanGrounds),
          tiled("ishiyama", "Ishiyama", "kobe", "an underground cavern and tunnel complex", 2,
                "solaris/10x10 IshiyamaNESW01.board", "solaris/10x10 IshiyamaNESW07.board",
                "solaris/10x10 IshiyamaNESW14.board", "solaris/10x10 IshiyamaNESW22.board"),
          own("white-lotus", "The White Lotus", "kobe", 4,
                "spotless white-stone ceremonial duel floor, ringed, open, no cover", 3301, S7ArenaBoards::whiteLotus),
          own("warren", "The Warren", "kobe", 1,
                "tenement maze; jump takes the rooftops + fire-escapes, the ground-level alley network is the fast "
                      + "(exposed) route for non-jumpers", 3302, S7ArenaBoards::warren),
          own("luthien-hall", "Luthien Hall", "kobe", 3,
                "civic parade ground + memorial park, long avenues, monument cover", 3303, S7ArenaBoards::luthienHall),
          own("shrine-grounds", "The Shrine Grounds", "kobe", 2,
                "shrine courtyards, statuary, shallow water channels/fords", 3304, S7ArenaBoards::shrineGrounds),
          main("factory", "The Factory", "montenegro", "an industrial maze, cover and catwalks",
                "solaris/24x21 TheFactory.board"),
          own("irian", "The Irian", "montenegro", 3,
                "modern glass-steel plaza, broad approaches, planter cover, open lanes", 3401, S7ArenaBoards::irian),
          own("allman-pit", "The Allman Pit", "montenegro", 2,
                "working-class high-rise canyon, avenues, cross-alleys, courtyards", 3402, S7ArenaBoards::allmanPit),
          own("docklands", "The Docklands", "montenegro", 1,
                "burned-out warehouses + toppled cranes; jump clears the water gaps + rubble, catwalks + loading "
                      + "ramps give ground movers a path", 3403, S7ArenaBoards::docklands),
          own("scrapworks", "The Scrapworks", "montenegro", 4,
                "open industrial wasteland, slag heaps + scrap hills, hazards underfoot", 3404,
                S7ArenaBoards::scrapworks),
          main("steiner-stadium", "Steiner Stadium", "silesia", "grand spectacle, open, with hazards for the crowd",
                "Solaris VII Maps/30x17 Coliseum.board"),
          own("black-thorne", "The Black Thorne", "silesia", 2,
                "kept-clean riverside strip, mixed blocks + parks, honest terrain", 3501, S7ArenaBoards::blackThorne),
          own("shieldhall", "Shieldhall", "silesia", 1,
                "lake islets + raised Thor's Shieldhall terrace; jump hops the islets, park causeways + footbridges "
                      + "connect them for non-jumpers", 3502, S7ArenaBoards::shieldhall),
          own("riverside", "The Riverside", "silesia", 3,
                "high-class waterfront esplanade, promenades, seawall cover, clean lanes", 3503,
                S7ArenaBoards::riverside),
          new Arena("defiance-arena", "Defiance Arena", "silesia", 4,
                "vast sectioned coliseum, multiple deployment zones for 2v2/3v3/4v4/FFA", true, null, List.of(), 0,
                3504, S7ArenaBoards::defiance));

    /**
     * What each arena's board is, for the battle-planning screen (s7.arena-boards/2 {@code description}): the twenty
     * generated boards as their painters draw them, the mains as their stock boards are. The battle-planning screen
     * shows it to both sides before a bout launches.
     */
    static final Map<String, String> DESCRIPTIONS = Map.ofEntries(
          Map.entry("jungle", "MegaMek's Jungle arena: dense woods and foliage over a 30x17 field, sight lines a few "
                + "hexes long; ambush country."),
          Map.entry("celestial", "A grand paved plaza: long open firing lanes, tower bases (hardened buildings) for "
                + "cover, a raised central dais."),
          Map.entry("ceres-bowl", "A clean municipal stadium: a paved bowl with low walls, its floor sunk a level in "
                + "the middle, mixed cover."),
          Map.entry("piers", "Pontoon platforms over deep channels (depth 3): plank bridges link every platform for "
                + "ground movers, houseboat roofs give jumpers a perch; boardwalks run the north and south edges."),
          Map.entry("labyrinth", "A rubble-choked tenement warren: one-hex lanes between solid blocks, blind corners, "
                + "fights at point-blank range."),
          Map.entry("davion-arena", "Boreal Reach, the Davion arena: a 26x12 ice field, open and flat; a stand-up "
                + "fight with little to hide behind."),
          Map.entry("achernar-yards", "Dockside hardstands: gantry cranes, warehouse walls for hard cover, long lanes "
                + "between them."),
          Map.entry("highmount", "Mesa tiers three levels apart (0, 3 and 6): jumpers scale the drops, switchback ramps "
                + "one level a hex carry everyone else; rooftops on the terrace, windswept scrub."),
          Map.entry("sortek", "A dense commercial core: office blocks, open plazas and a sunken transit cut across the "
                + "middle."),
          Map.entry("guzman-grounds", "A flat slum clearing strewn with rubble: a bare killing floor, almost no "
                + "cover."),
          Map.entry("ishiyama", "Underground caverns and tunnels between walls of impassable rock, with standing "
                + "water: assembled at random from the Ishiyama tiles for each bout, and every combatant starts at "
                + "a random spot (Player's Book p.54)."),
          Map.entry("white-lotus", "A spotless white-stone duel floor ringed by a wall: open, no cover at all."),
          Map.entry("warren", "Tenement blocks two to three floors high (rooftops and fire escapes for jumpers) over "
                + "a ground-level alley network, the fast but exposed route."),
          Map.entry("luthien-hall", "A civic parade ground and memorial park: long avenues, monuments for cover."),
          Map.entry("shrine-grounds", "Shrine courtyards and statuary cut by shallow water channels, crossed at "
                + "fords."),
          Map.entry("factory", "The Factory, a converted shuttlecraft plant: an industrial maze of buildings, cover and "
                + "catwalks on a 24x21 board."),
          Map.entry("irian", "A glass-steel plaza: broad paved approaches, planter cover, open lanes."),
          Map.entry("allman-pit", "High-rises walling a canyon: avenues, cross-alleys and courtyards."),
          Map.entry("docklands", "Burned-out warehouses and toppled cranes: water gaps and rubble for jumpers to clear, "
                + "catwalks and loading ramps as the ground route."),
          Map.entry("scrapworks", "An open industrial wasteland: slag heaps and scrap hills, magma pools and fuel tanks "
                + "underfoot."),
          Map.entry("steiner-stadium", "The 30x17 Coliseum: a grand open stadium floor with hazards set for the "
                + "crowd."),
          Map.entry("black-thorne", "A kept-clean riverside strip: mixed blocks and parks, honest terrain."),
          Map.entry("shieldhall", "Lake islets and the raised Thor's Shieldhall terrace: jumpers hop the islets, park "
                + "causeways and long footbridges connect them for everyone else."),
          Map.entry("riverside", "A waterfront esplanade: the river along the west edge (landing stages up to the "
                + "seawall's stairs), promenades, seawall cover, villas, clean lanes."),
          Map.entry("defiance-arena", "A vast sectioned coliseum: hardened two-floor section walls split the floor "
                + "into a 3x3 grid with wide gaps; eight entrances (the west and east gates for team bouts, the "
                + "north and south gates, four corner pens for a melee)."));

    // -----------------------------------------------------------------------------------------------------------------
    // Where each arena's combatants start (E1 + E2, 2026-11-10)
    // -----------------------------------------------------------------------------------------------------------------

    /**
     * How an arena seats its sides: {@code ENTRANCES} the generated boards' four painted entrances; {@code ENDS} a
     * main's stock board, entered at its opposite ends (map edges); {@code RAMPS} entry ramps at opposite ends of the
     * floor (painted as deployment zones at load); {@code RANDOM} Ishiyama's random starts.
     */
    public enum StartRule {
        ENTRANCES, ENDS, RAMPS, RANDOM;

        public String json() {
            return name().toLowerCase();
        }
    }

    /**
     * One way in: its label, the map edge it faces ("west", "east", "north", "south"), and either the painted zone
     * it is ({@code zone}, our boards) or, on a stock board, the edge itself ({@code mouth} null) or the hex a ramp
     * opens onto the floor at ({@code mouth}: the zone painted round it at load, {@link S7Boards}).
     */
    public record Entrance(String label, String edge, @Nullable Integer zone, @Nullable Coords mouth) {}

    /**
     * An arena's start rule: the rule, where its sides come in (in side order: a two-sided bout takes the first two,
     * a free-for-all goes round them all in turn), a line for the briefing, the book it rests on and its flag.
     */
    public record Start(StartRule rule, List<Entrance> entrances, String note, @Nullable String cite,
          @Nullable String flag) {}

    static Entrance edge(String label, String edge) {
        return new Entrance(label, edge, null, null);
    }

    /** A stock main entered at its west and east ends, the north and south edges taking a melee's extra sides. */
    static Start ends(String note, @Nullable String cite, @Nullable String flag) {
        return new Start(StartRule.ENDS, List.of(edge("West end", "west"), edge("East end", "east"),
              edge("North edge", "north"), edge("South edge", "south")), note, cite, flag);
    }

    /** The mark on the mains' starts the Player's Book leaves open (E2): app-written, ratified by John on 2026-11-10. */
    static final String CANON_CONFIRMED = "[canon — confirmed 2026-11-10]";

    /**
     * Steiner Stadium's ramps on its stock board (the 30x17 Coliseum): the sand floor's two ramps up from the
     * underground 'Mech bays open at the floor's north end (the gap at hex 1602) and its south end (1616). Each side
     * deploys round its ramp's mouth ({@link S7Boards#paintRamps}).
     */
    static final Coords STEINER_NORTH_RAMP = new Coords(15, 1);
    static final Coords STEINER_SOUTH_RAMP = new Coords(15, 15);

    /**
     * The mains' start rules (E2, 2026-11-10; the generated boards' are their entrances, {@link #start}): per the
     * Solaris VII Player's Book where it says how combatants enter, else at opposite ends of the stock board along its
     * long axis, {@link #CANON_CONFIRMED}. A melee's extra sides take the remaining edges.
     */
    static final Map<String, Start> MAIN_STARTS = Map.of(
          "steiner-stadium", new Start(StartRule.RAMPS, List.of(
                new Entrance("North ramp", "north", 1, STEINER_NORTH_RAMP),
                new Entrance("South ramp", "south", 2, STEINER_SOUTH_RAMP),
                edge("West wall", "west"), edge("East 'Mech bays", "east")),
                "Combatants enter by the ramps at either end of the stadium, up from the underground 'Mech bays onto "
                      + "the sand: side A at the north ramp, side B at the south.",
                "Solaris VII Player's Book p.60", CANON_CONFIRMED + " (which ramp is which end of the stock board)"),
          "factory", ends("The Book gives no entry: the sides start at opposite ends of the complex, west and east.",
                "Solaris VII Player's Book p.49", CANON_CONFIRMED),
          "davion-arena", ends("The Book gives no entry: the sides start at opposite ends of the field, west and east "
                + "(its long axis).", "Solaris VII Player's Book p.46", CANON_CONFIRMED),
          "jungle", ends("'Mechs ride elevators up from the service bunker into the arena; here the sides start at "
                + "opposite ends of the jungle, west (by the high ground) and east.", "Solaris VII Player's Book "
                + "pp.56-57", CANON_CONFIRMED),
          "ishiyama", new Start(StartRule.RANDOM, List.of(), "Every combatant is transported to a random spot of its "
                + "own in a layout drawn for the bout.", "Solaris VII Player's Book p.54", FLAG));

    /** An arena's start rule: a main's from {@link #MAIN_STARTS}, a generated board's its four entrances. */
    public static Start start(Arena arena) {
        if (!arena.generated()) {
            Start start = MAIN_STARTS.get(arena.key());
            if (start == null) {
                throw new IllegalStateException("No start rule for " + arena.key());
            }
            return start;
        }
        Canvas canvas = paint(arena);
        List<Entrance> entrances = new ArrayList<>();
        List<Integer> order = arena.multiFormat() ? DEFIANCE_FFA_ZONES : FOUR_SIDED_FFA_ZONES;
        for (int zone : order) {
            entrances.add(new Entrance(canvas.zoneLabels.get(zone), EDGES.get(zone), zone, null));
        }
        return new Start(StartRule.ENTRANCES, entrances, arena.multiFormat()
              ? "Two sides enter through the west and east gates (or the north and south); a free-for-all starts in the "
                    + "four corner pens, then the gates."
              : "Two sides enter through opposite entrances (west and east, or north and south); a free-for-all goes "
                    + "round all four.", null, FLAG);
    }

    /** The edge each of the four entrances faces. */
    static final Map<Integer, String> EDGES = Map.of(WEST, "west", EAST, "east", NORTH, "north", SOUTH, "south", 5,
          "northwest", 6, "northeast", 7, "southwest", 8, "southeast");

    /** The arena whose (single, untiled) board this is, if any: a Reaches venue or a training map has none. */
    public static @Nullable Arena byBoard(@Nullable String board) {
        if (board == null) {
            return null;
        }
        String clean = board.replace('\\', '/');
        return ARENAS.stream().filter(a -> a.tiles().isEmpty() && a.board().equals(clean)).findFirst().orElse(null);
    }

    public static String description(Arena arena) {
        String d = DESCRIPTIONS.get(arena.key());
        if (d == null) {
            throw new IllegalStateException("No description for " + arena.key());
        }
        return d;
    }

    public static Arena arena(String key) {
        return ARENAS.stream().filter(a -> a.key().equals(key)).findFirst()
              .orElseThrow(() -> new IllegalArgumentException("No arena " + key));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // The canvas: a board being painted
    // -----------------------------------------------------------------------------------------------------------------

    /** Light, medium, heavy, hardened building CFs (the engine's defaults per type). */
    static final int[] BUILDING_CF = { 0, 15, 40, 90, 120 };

    /**
     * A board being painted: each hex's elevation and terrains (type name to "level" or "level:exits"), and the
     * deployment zones. The painters only use the engine's terrain names; {@link #toBoard} hands the result to the
     * engine's own {@link Board}, which validates and saves it.
     */
    public static final class Canvas {
        final int width;
        final int height;
        final Random random;
        final int[][] level;
        final List<Map<String, String>> terrains = new ArrayList<>();
        final int[][] zones;
        final Map<Integer, String> zoneLabels = new TreeMap<>();
        String theme = "";

        Canvas(int width, int height, long seed) {
            this.width = width;
            this.height = height;
            this.random = new Random(seed);
            level = new int[width][height];
            zones = new int[width][height];
            for (int i = 0; i < width * height; i++) {
                terrains.add(new TreeMap<>());
            }
        }

        boolean in(int x, int y) {
            return (x >= 0) && (y >= 0) && (x < width) && (y < height);
        }

        Map<String, String> at(int x, int y) {
            return terrains.get(y * width + x);
        }

        boolean has(int x, int y, String type) {
            return in(x, y) && at(x, y).containsKey(type);
        }

        int depth(int x, int y) {
            return has(x, y, "water") ? Integer.parseInt(at(x, y).get("water")) : 0;
        }

        /** Applies {@code paint} to every hex of the rectangle (inclusive, clipped to the board). */
        Canvas rect(int x0, int y0, int x1, int y1, HexPaint paint) {
            for (int x = Math.max(0, Math.min(x0, x1)); x <= Math.min(width - 1, Math.max(x0, x1)); x++) {
                for (int y = Math.max(0, Math.min(y0, y1)); y <= Math.min(height - 1, Math.max(y0, y1)); y++) {
                    paint.apply(this, x, y);
                }
            }
            return this;
        }

        Canvas all(HexPaint paint) {
            return rect(0, 0, width - 1, height - 1, paint);
        }

        /** Applies {@code paint} within an ellipse centred on (cx, cy). */
        Canvas ellipse(double cx, double cy, double rx, double ry, HexPaint paint) {
            for (int x = 0; x < width; x++) {
                for (int y = 0; y < height; y++) {
                    double dx = (x - cx) / rx;
                    double dy = (y - cy) / ry;
                    if ((dx * dx) + (dy * dy) <= 1.0) {
                        paint.apply(this, x, y);
                    }
                }
            }
            return this;
        }

        /** Applies {@code paint} to about {@code share} of the rectangle's hexes, at random (seeded). */
        Canvas scatter(int x0, int y0, int x1, int y1, double share, HexPaint paint) {
            return rect(x0, y0, x1, y1, (c, x, y) -> {
                if (c.random.nextDouble() < share) {
                    paint.apply(c, x, y);
                }
            });
        }

        int nextInt(int bound) {
            return random.nextInt(bound);
        }
    }

    /** Paints one hex. */
    @FunctionalInterface
    public interface HexPaint {
        void apply(Canvas c, int x, int y);

        default HexPaint and(HexPaint next) {
            return (c, x, y) -> {
                apply(c, x, y);
                next.apply(c, x, y);
            };
        }
    }

    // The palette ------------------------------------------------------------------------------------------------------

    /** Bare ground at an elevation: every terrain (but a zone) gone. */
    static HexPaint clear(int elevation) {
        return (c, x, y) -> {
            c.at(x, y).clear();
            c.level[x][y] = elevation;
        };
    }

    static HexPaint elevation(int elevation) {
        return (c, x, y) -> c.level[x][y] = elevation;
    }

    static HexPaint raise(int by) {
        return (c, x, y) -> c.level[x][y] += by;
    }

    static HexPaint terrain(String type, String value) {
        return (c, x, y) -> c.at(x, y).put(type, value);
    }

    static final HexPaint PAVEMENT = (c, x, y) -> {
        c.at(x, y).keySet().removeIf(t -> !t.equals("road"));
        c.at(x, y).put("pavement", "1");
    };

    static final HexPaint ROAD = (c, x, y) -> {
        c.at(x, y).keySet().removeIf(t -> !t.equals("pavement"));
        c.at(x, y).put("road", "1");
    };

    static HexPaint rubble(int kind) {
        return (c, x, y) -> {
            if (!c.has(x, y, "building") && !c.has(x, y, "water")) {
                c.at(x, y).remove("pavement");
                c.at(x, y).remove("road");
                c.at(x, y).put("rubble", String.valueOf(kind));
            }
        };
    }

    static final HexPaint ROUGH = (c, x, y) -> {
        if (!c.has(x, y, "building") && !c.has(x, y, "water")) {
            c.at(x, y).remove("pavement");
            c.at(x, y).put("rough", "1");
        }
    };

    static final HexPaint INDUSTRIAL = (c, x, y) -> c.at(x, y).put("industrial", "1");

    /** Woods: light or heavy, foliage two levels high. */
    static HexPaint woods(boolean heavy) {
        return (c, x, y) -> {
            if (!c.has(x, y, "building") && !c.has(x, y, "water")) {
                c.at(x, y).remove("pavement");
                c.at(x, y).put("woods", heavy ? "2" : "1");
                c.at(x, y).put("foliage_elev", "2");
            }
        };
    }

    /** Planters and low shrubs: light woods, one level high. */
    static final HexPaint PLANTER = (c, x, y) -> {
        if (!c.has(x, y, "building") && !c.has(x, y, "water")) {
            c.at(x, y).put("woods", "1");
            c.at(x, y).put("foliage_elev", "1");
        }
    };

    static HexPaint water(int depth) {
        return (c, x, y) -> {
            c.at(x, y).clear();
            c.at(x, y).put("water", String.valueOf(depth));
        };
    }

    /** A building hex: type 1 light ... 4 hardened, {@code floors} levels high, at the type's CF. */
    static HexPaint building(int type, int floors) {
        return (c, x, y) -> {
            c.at(x, y).keySet().removeIf(t -> !t.equals("pavement"));
            c.at(x, y).put("building", String.valueOf(type));
            c.at(x, y).put("bldg_elev", String.valueOf(floors));
            c.at(x, y).put("bldg_cf", String.valueOf(BUILDING_CF[type]));
        };
    }

    /** A bridge deck (light, one level up) over water; its exits are worked out when the board is finished. */
    static final HexPaint BRIDGE = (c, x, y) -> {
        c.at(x, y).put("bridge", "1");
        c.at(x, y).put("bridge_elev", "1");
        c.at(x, y).put("bridge_cf", "40");
    };

    static HexPaint magma(int kind) {
        return (c, x, y) -> {
            c.at(x, y).clear();
            c.at(x, y).put("magma", String.valueOf(kind));
        };
    }

    /** A fuel tank (hazard): explodes when destroyed. */
    static final HexPaint FUEL_TANK = (c, x, y) -> {
        c.at(x, y).clear();
        c.at(x, y).put("fuel_tank", "1");
        c.at(x, y).put("fuel_tank_cf", "40");
        c.at(x, y).put("fuel_tank_elev", "1");
        c.at(x, y).put("fuel_tank_magn", "40");
    };

    /** Marks a hex as part of deployment zone {@code id} (1-31), clearing anything that would block a deploy. */
    static HexPaint zone(int id) {
        return (c, x, y) -> {
            Map<String, String> hex = c.at(x, y);
            if (hex.containsKey("building") || hex.containsKey("magma") || hex.containsKey("fuel_tank")
                  || (c.depth(x, y) > 0) || hex.containsKey("bridge")) {
                hex.clear();
                hex.put("pavement", "1");
            }
            c.zones[x][y] |= 1 << (id - 1);
        };
    }

    // Common layouts ---------------------------------------------------------------------------------------------------

    /**
     * The four entrances every generated board has (E1, 2026-11-10): zone 1 along the west edge and zone 2 along the
     * east ({@code depth} columns, full height, as R3 had them), zone 3 along the north edge and zone 4 along the south
     * ({@link #NORTH_SOUTH_DEPTH} rows, between the west and east bands so no hex is in two). A two-sided bout enters
     * through an opposite pair (west/east by default, north/south when the bout asks), a free-for-all goes round all
     * four. The north and south entrances are named after the east one ("East quay" makes "North quay", "South
     * quay").
     */
    static void entrances(Canvas c, int depth, String west, String east) {
        c.rect(0, 0, depth - 1, c.height - 1, zone(WEST));
        c.rect(c.width - depth, 0, c.width - 1, c.height - 1, zone(EAST));
        c.rect(depth, 0, c.width - depth - 1, NORTH_SOUTH_DEPTH - 1, zone(NORTH));
        c.rect(depth, c.height - NORTH_SOUTH_DEPTH, c.width - depth - 1, c.height - 1, zone(SOUTH));
        String place = east.startsWith("East ") ? east.substring(5) : east;
        c.zoneLabels.put(WEST, west);
        c.zoneLabels.put(EAST, east);
        c.zoneLabels.put(NORTH, "North " + place);
        c.zoneLabels.put(SOUTH, "South " + place);
    }

    /** A block of buildings (one building per hex, so each can fall alone). */
    static void block(Canvas c, int x0, int y0, int x1, int y1, int type, int minFloors, int maxFloors) {
        c.rect(x0, y0, x1, y1, (cv, x, y) -> building(type, minFloors + cv.nextInt(maxFloors - minFloors + 1))
              .apply(cv, x, y));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // The twenty boards. Each painter starts from bare level-0 ground. [canon — confirmed 2026-11-10] all of them.
    // -----------------------------------------------------------------------------------------------------------------

    /** Class 1, The Piers: pontoon platforms over deep channels, plank bridges between them, houseboat roofs. */
    static void piers(Canvas c) {
        c.theme = "";
        c.all(water(3));
        // boardwalks along the north and south edges (the deploy quays)
        c.rect(0, 0, c.width - 1, 2, clear(0).and(PAVEMENT));
        c.rect(0, c.height - 3, c.width - 1, c.height - 1, clear(0).and(PAVEMENT));
        // a 3x3 grid of pontoon platforms, two-hex channels between them
        int[] xs = { 1, 6, 11 };
        int[] ys = { 4, 8, 12 };
        for (int px : xs) {
            for (int py : ys) {
                c.rect(px, py, px + 3, py + 2, clear(0).and(PAVEMENT));
                // a houseboat roof on most platforms: a light building one floor high, a rooftop for jumpers
                if (c.nextInt(3) > 0) {
                    c.rect(px + 1, py + 1, px + 2, py + 1, building(1, 1));
                }
            }
        }
        // plank bridges: across each channel, so a ground mover can reach every platform
        for (int px : xs) {
            c.rect(px + 1, 3, px + 1, 3, BRIDGE);
            for (int i = 0; i < ys.length - 1; i++) {
                c.rect(px + 2, ys[i] + 3, px + 2, ys[i + 1] - 1, BRIDGE);
            }
            c.rect(px + 1, ys[2] + 3, px + 1, c.height - 4, BRIDGE);
        }
        for (int py : ys) {
            for (int i = 0; i < xs.length - 1; i++) {
                c.rect(xs[i] + 4, py + 1, xs[i + 1] - 1, py + 1, BRIDGE);
            }
        }
        entrances(c, 3, "West quay", "East quay");
    }

    /** Class 2, The Ceres Bowl: a clean municipal stadium, low walls, a sunken floor. */
    static void ceresBowl(Canvas c) {
        c.all(PAVEMENT);
        // the sunken floor: one level down in the middle
        c.ellipse(c.width / 2.0, c.height / 2.0, 6.5, 5.0, elevation(-1));
        // the ring of low walls, broken by gates
        c.ellipse(c.width / 2.0, c.height / 2.0, 9.0, 7.5, (cv, x, y) -> {
            double dx = (x - cv.width / 2.0) / 9.0;
            double dy = (y - cv.height / 2.0) / 7.5;
            double r = Math.sqrt((dx * dx) + (dy * dy));
            if ((r > 0.82) && (((x + y) % 4) != 0)) {
                building(1, 1).apply(cv, x, y);
            }
        });
        // mixed cover inside: short wall stubs
        c.rect(7, 8, 8, 8, building(2, 1));
        c.rect(13, 10, 14, 10, building(2, 1));
        c.scatter(3, 4, c.width - 4, c.height - 5, 0.04, building(1, 1));
        entrances(c, 3, "West stand", "East stand");
    }

    /** Class 3, The Celestial: a grand plaza, long paved lanes, tower bases for cover, a central dais. */
    static void celestial(Canvas c) {
        c.all(PAVEMENT);
        // the long lanes: three avenues north to south
        for (int x : new int[] { 4, 12, 21 }) {
            c.rect(x, 0, x, c.height - 1, ROAD);
        }
        // tower bases: hardened 2x2 bases flanking the lanes
        for (int[] base : new int[][] { { 7, 5 }, { 16, 5 }, { 7, 14 }, { 16, 14 }, { 1, 9 }, { 23, 10 } }) {
            c.rect(base[0], base[1], base[0] + 1, base[1] + 1, building(4, 4));
        }
        // the central dais: a raised ring and its top
        c.ellipse(c.width / 2.0, c.height / 2.0, 3.6, 3.0, elevation(1));
        c.ellipse(c.width / 2.0, c.height / 2.0, 2.0, 1.6, elevation(2));
        entrances(c, 3, "West steps", "East steps");
    }

    /** Class 4, The Labyrinth: a rubble-choked warren of tenements, one-hex lanes, blind corners. */
    static void labyrinth(Canvas c) {
        // blocks three hexes deep, separated by one-hex lanes, some lanes blocked by rubble or a jog
        for (int bx = 1; bx < c.width - 1; bx += 4) {
            for (int by = 4; by < c.height - 4; by += 4) {
                block(c, bx, by, Math.min(bx + 2, c.width - 2), Math.min(by + 2, c.height - 5), 2, 2, 3);
            }
        }
        // collapsed blocks become rubble fields; rubble chokes the lanes
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.12, (cv, x, y) -> {
            if (cv.has(x, y, "building")) {
                cv.at(x, y).clear();
            }
            rubble(1).apply(cv, x, y);
        });
        // blind corners: wall stubs across a few lane mouths
        for (int i = 0; i < 8; i++) {
            int x = 4 + (4 * c.nextInt(6));
            int y = 4 + c.nextInt(c.height - 8);
            if (c.in(x, y)) {
                building(3, 2).apply(c, x, y);
            }
        }
        entrances(c, 3, "West gate", "East gate");
    }

    /** Class 1, The Highmount: mesa tiers three levels apart (jump), switchback ramps between them (walk). */
    static void highmount(Canvas c) {
        c.theme = "";
        // the tiers: 0 at the south foot, 3 across the middle terrace, 6 on the north-central mesa
        c.rect(0, 0, c.width - 1, 11, elevation(3));
        c.rect(3, 2, 12, 6, elevation(6));
        // switchback ramps: one level a hex, so a 'Mech walks up where a jumper leaps
        int[][] lowRamp = { { 2, 12, 2 }, { 3, 13, 1 } };
        for (int[] r : lowRamp) {
            c.rect(r[0], r[1] - 1, r[0] + 1, r[1] - 1, elevation(r[2]));
        }
        c.rect(12, 12, 13, 12, elevation(2));
        c.rect(12, 13, 13, 13, elevation(1));
        c.rect(1, 12, 3, 12, elevation(2));
        c.rect(1, 13, 3, 13, elevation(1));
        c.rect(13, 4, 13, 4, elevation(5));
        c.rect(14, 4, 14, 4, elevation(4));
        c.rect(7, 7, 8, 7, elevation(5));
        c.rect(7, 8, 8, 8, elevation(4));
        // rooftops on the terrace and the foot: shortcuts for jumpers
        c.rect(1, 8, 2, 9, building(2, 2));
        c.rect(13, 8, 14, 9, building(2, 2));
        c.rect(6, 14, 7, 14, building(1, 2));
        c.rect(10, 14, 11, 14, building(1, 2));
        // windswept scrub
        c.scatter(0, 0, c.width - 1, c.height - 1, 0.06, ROUGH);
        // the entrances: west and east, across the terrace and down to the foot
        entrances(c, 2, "West ridge", "East ridge");
    }

    /** Class 2, The Sortek: office blocks, plazas, a sunken transit cut. */
    static void sortek(Canvas c) {
        c.all(PAVEMENT);
        int[][] blocks = { { 2, 4, 5, 6 }, { 9, 4, 12, 6 }, { 16, 4, 19, 6 }, { 2, 11, 5, 13 }, { 16, 11, 19, 13 } };
        for (int[] b : blocks) {
            block(c, b[0], b[1], b[2], b[3], 2, 3, 5);
        }
        // the central plaza with a planter
        c.rect(10, 11, 11, 12, PLANTER);
        // the transit cut: a sunken road east to west, crossed at street level by two bridges
        c.rect(0, 9, c.width - 1, 9, elevation(-1).and(ROAD));
        // the cross streets
        c.rect(7, 0, 7, c.height - 1, ROAD);
        c.rect(14, 0, 14, c.height - 1, ROAD);
        c.rect(7, 9, 7, 9, elevation(0));
        c.rect(14, 9, 14, 9, elevation(0));
        entrances(c, 3, "West plaza", "East plaza");
    }

    /** Class 3, Achernar Yards: hardstands, gantry cranes, warehouse walls, long lanes. */
    static void achernarYards(Canvas c) {
        c.all(PAVEMENT);
        // the harbour along the east edge
        c.rect(c.width - 3, 0, c.width - 1, c.height - 1, water(2));
        // warehouse walls: long heavy blocks with lanes between
        c.rect(3, 5, 9, 6, building(3, 2));
        c.rect(14, 14, 20, 15, building(3, 2));
        c.rect(3, 14, 6, 15, building(3, 2));
        c.rect(16, 5, 20, 6, building(3, 2));
        // gantry cranes: tall single towers on industrial hardstands
        for (int[] g : new int[][] { { 11, 9 }, { 11, 12 }, { 19, 9 }, { 6, 10 } }) {
            c.rect(g[0] - 1, g[1] - 1, g[0] + 1, g[1] + 1, INDUSTRIAL);
            building(4, 5).apply(c, g[0], g[1]);
        }
        entrances(c, 3, "West hardstand", "East hardstand");
    }

    /** Class 4, Guzman Grounds: a flat clearing strewn with rubble, a bare killing floor. */
    static void guzmanGrounds(Canvas c) {
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.14, rubble(1));
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.03, ROUGH);
        entrances(c, 3, "West shanties", "East shanties");
    }

    /** Class 4, The White Lotus: a white-stone duel floor, ringed by a wall, open, no cover. */
    static void whiteLotus(Canvas c) {
        c.theme = "";
        c.all(PAVEMENT);
        // the ring: a hardened wall round the floor, gates north and south
        c.rect(0, 0, c.width - 1, c.height - 1, (cv, x, y) -> {
            boolean edge = (x == 0) || (x == cv.width - 1);
            if (edge && (y > 2) && (y < cv.height - 3)) {
                building(4, 2).apply(cv, x, y);
            }
        });
        entrances(c, 3, "West gate", "East gate");
    }

    /** Class 1, The Warren: tenement blocks two-three floors (rooftops), an alley network on the ground. */
    static void warren(Canvas c) {
        c.all(ROAD);
        for (int bx = 0; bx < c.width; bx += 4) {
            for (int by = 3; by < c.height - 3; by += 3) {
                block(c, bx, by, Math.min(bx + 2, c.width - 1), Math.min(by + 1, c.height - 4), 1, 2, 3);
            }
        }
        // fire-escape stubs: one-floor annexes a jumper can step up through
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.05, (cv, x, y) -> {
            if (!cv.has(x, y, "building")) {
                building(1, 1).apply(cv, x, y);
            }
        });
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.04, rubble(1));
        entrances(c, 2, "West alleys", "East alleys");
    }

    /** Class 3, Luthien Hall: a parade ground, long avenues, a memorial park, monuments. */
    static void luthienHall(Canvas c) {
        c.all(PAVEMENT);
        c.rect(0, 5, c.width - 1, 5, ROAD);
        c.rect(0, 15, c.width - 1, 15, ROAD);
        c.rect(12, 0, 13, c.height - 1, ROAD);
        // the memorial park, west
        c.rect(1, 7, 8, 13, woods(false));
        c.rect(3, 9, 5, 11, woods(true));
        // monuments: hardened plinths on the parade ground
        for (int[] m : new int[][] { { 12, 10 }, { 18, 8 }, { 18, 12 }, { 22, 10 }, { 5, 10 } }) {
            building(4, 2).apply(c, m[0], m[1]);
        }
        // the hall itself, east
        c.rect(23, 6, 25, 14, building(4, 3));
        c.rect(23, 9, 25, 11, PAVEMENT);
        entrances(c, 3, "West avenue", "East avenue");
    }

    /** Class 2, The Shrine Grounds: courtyards, statuary, shallow water channels with fords. */
    static void shrineGrounds(Canvas c) {
        c.all(PAVEMENT);
        // two shallow channels east to west, fordable (depth 1) with a deeper pool between them
        c.rect(0, 6, c.width - 1, 6, water(1));
        c.rect(0, 12, c.width - 1, 12, water(1));
        c.ellipse(c.width / 2.0, 9, 3.0, 1.5, water(2));
        // stepping stones (fords at depth 0) across the channels
        for (int x : new int[] { 4, 11, 17 }) {
            c.rect(x, 6, x, 6, water(0));
            c.rect(x, 12, x, 12, water(0));
        }
        // statuary: single hardened statues round the courtyards
        for (int[] s : new int[][] { { 3, 4 }, { 18, 4 }, { 3, 14 }, { 18, 14 }, { 7, 9 }, { 15, 9 } }) {
            building(4, 1).apply(c, s[0], s[1]);
        }
        // the shrine halls, light timber
        c.rect(9, 2, 12, 3, building(1, 2));
        c.rect(9, 15, 12, 16, building(1, 2));
        c.scatter(0, 0, c.width - 1, c.height - 1, 0.04, PLANTER);
        entrances(c, 2, "West courtyard", "East courtyard");
    }

    /** Class 3, The Irian: a glass-steel plaza, broad approaches, planter cover, open lanes. */
    static void irian(Canvas c) {
        c.all(PAVEMENT);
        // Marik Tower and its wings, east and west of the plaza
        c.rect(0, 7, 3, 13, building(2, 4));
        c.rect(22, 7, 25, 13, building(2, 4));
        c.rect(11, 9, 14, 11, building(3, 5));
        // planters: low cover in lines along the approaches
        for (int x = 4; x < 22; x += 3) {
            PLANTER.apply(c, x, 5);
            PLANTER.apply(c, x + 1, 15);
        }
        c.rect(0, 3, c.width - 1, 3, ROAD);
        c.rect(0, 17, c.width - 1, 17, ROAD);
        entrances(c, 3, "West approach", "East approach");
    }

    /** Class 2, The Allman Pit: high-rises walling a canyon, avenues, cross-alleys, courtyards. */
    static void allmanPit(Canvas c) {
        c.all(PAVEMENT);
        // the canyon walls: high-rises along east and west
        block(c, 0, 3, 3, c.height - 4, 3, 4, 6);
        block(c, c.width - 4, 3, c.width - 1, c.height - 4, 3, 4, 6);
        // the avenue up the middle, cross-alleys through the walls
        c.rect(10, 0, 11, c.height - 1, ROAD);
        for (int y : new int[] { 6, 12 }) {
            c.rect(0, y, c.width - 1, y, ROAD);
        }
        // courtyard blocks inside the canyon
        block(c, 5, 8, 7, 10, 2, 2, 3);
        block(c, 14, 8, 16, 10, 2, 2, 3);
        c.rect(6, 9, 6, 9, PAVEMENT);
        c.rect(15, 9, 15, 9, PAVEMENT);
        entrances(c, 3, "West end", "East end");
    }

    /** Class 1, The Docklands: burned-out warehouses, toppled cranes, water gaps, catwalks, loading ramps. */
    static void docklands(Canvas c) {
        c.all(PAVEMENT);
        // the river slips: two water gaps east to west
        c.rect(0, 6, c.width - 1, 7, water(2));
        c.rect(0, 11, c.width - 1, 11, water(2));
        // catwalks across them
        c.rect(3, 6, 3, 7, BRIDGE);
        c.rect(12, 6, 12, 7, BRIDGE);
        c.rect(7, 11, 7, 11, BRIDGE);
        // burned-out warehouses: light shells and rubble
        c.rect(1, 3, 4, 4, building(1, 2));
        c.rect(10, 13, 13, 14, building(1, 2));
        c.scatter(0, 2, c.width - 1, c.height - 3, 0.10, rubble(1));
        // toppled cranes: industrial wreckage lying across the yard
        c.rect(6, 4, 11, 4, INDUSTRIAL);
        c.rect(1, 9, 5, 9, INDUSTRIAL);
        // a loading ramp up to a dock roof, one level a hex
        c.rect(8, 8, 8, 9, elevation(1));
        c.rect(9, 8, 10, 9, elevation(2));
        entrances(c, 2, "West wharf", "East wharf");
    }

    /** Class 4, The Scrapworks: an open wasteland, slag heaps and scrap hills, hazards underfoot. */
    static void scrapworks(Canvas c) {
        c.all(ROUGH);
        // slag heaps and scrap hills
        c.ellipse(7, 9, 3.5, 2.5, elevation(1));
        c.ellipse(7, 9, 1.6, 1.2, elevation(2));
        c.ellipse(22, 11, 4.0, 3.0, elevation(1));
        c.ellipse(22, 11, 2.0, 1.5, elevation(3));
        c.ellipse(15, 6, 2.0, 1.5, elevation(1));
        c.scatter(0, 3, c.width - 1, c.height - 4, 0.10, rubble(1));
        // hazards: slag pools (magma crust, a liquid heart) and fuel tanks
        c.ellipse(14, 14, 1.8, 1.2, magma(1));
        magma(2).apply(c, 14, 14);
        c.ellipse(26, 5, 1.4, 1.0, magma(1));
        FUEL_TANK.apply(c, 10, 12);
        FUEL_TANK.apply(c, 19, 7);
        c.rect(3, 5, 4, 6, INDUSTRIAL);
        c.rect(25, 15, 26, 16, INDUSTRIAL);
        entrances(c, 3, "West spoil", "East spoil");
    }

    /** Class 2, The Black Thorne: a riverside strip, mixed blocks and parks, honest terrain. */
    static void blackThorne(Canvas c) {
        c.all(PAVEMENT);
        c.rect(0, 9, c.width - 1, 9, ROAD);
        c.rect(c.width - 3, 0, c.width - 1, c.height - 1, water(1));
        c.rect(c.width - 2, 0, c.width - 1, c.height - 1, water(2));
        block(c, 2, 4, 5, 6, 2, 2, 3);
        block(c, 10, 11, 13, 13, 2, 2, 3);
        c.rect(10, 4, 14, 7, woods(false));
        c.rect(2, 11, 6, 14, woods(false));
        c.rect(4, 12, 4, 12, woods(true));
        entrances(c, 3, "West embankment", "East embankment");
    }

    /** Class 1, Shieldhall: lake islets, the raised terrace, causeways and footbridges. */
    static void shieldhall(Canvas c) {
        c.all(water(2));
        // the shores: the deploy lawns north and south
        c.rect(0, 0, c.width - 1, 1, clear(0));
        c.rect(0, c.height - 2, c.width - 1, c.height - 1, clear(0));
        // Thor's Shieldhall terrace: a raised islet three levels up (jumpers), ramps on its south face (walkers)
        c.ellipse(8, 5, 3.5, 2.5, clear(0).and(elevation(3)));
        c.rect(7, 8, 9, 8, clear(0).and(elevation(2)));
        c.rect(7, 9, 9, 9, clear(0).and(elevation(1)));
        building(2, 2).apply(c, 8, 4);
        // the islets, wooded parkland
        for (int[] islet : new int[][] { { 3, 11 }, { 12, 11 }, { 3, 4 }, { 13, 5 } }) {
            c.ellipse(islet[0], islet[1], 1.8, 1.4, clear(0).and(woods(false)));
        }
        // causeways (park paths at water level) and footbridges linking shore, islets and terrace
        c.rect(8, 10, 8, 14, clear(0).and(PAVEMENT));
        c.rect(4, 11, 11, 11, clear(0).and(PAVEMENT));
        c.rect(3, 2, 3, 3, BRIDGE);
        c.rect(13, 2, 13, 4, BRIDGE);
        c.rect(3, 13, 3, 14, BRIDGE);
        c.rect(12, 13, 12, 14, BRIDGE);
        // the long footbridges down each side of the lake, north islets to south islets (the walkers' way round
        // the terrace, whose north face is a jump)
        c.rect(3, 6, 3, 9, BRIDGE);
        c.rect(13, 7, 13, 9, BRIDGE);
        entrances(c, 2, "West lawn", "East lawn");
    }

    /** Class 3, The Riverside: an esplanade, promenades, seawall cover, the water along the west. */
    static void riverside(Canvas c) {
        c.all(PAVEMENT);
        c.rect(0, 0, 3, c.height - 1, water(2));
        c.rect(4, 0, 4, c.height - 1, water(1));
        // the seawall: hardened, low, broken by stairs
        c.rect(5, 2, 5, c.height - 3, (cv, x, y) -> {
            if ((y % 5) != 0) {
                building(4, 1).apply(cv, x, y);
            }
        });
        // promenades and the villas behind them
        c.rect(6, 0, 6, c.height - 1, ROAD);
        c.rect(14, 0, 14, c.height - 1, ROAD);
        block(c, 19, 4, 23, 7, 2, 2, 3);
        block(c, 19, 13, 23, 16, 2, 2, 3);
        c.rect(9, 8, 11, 12, PLANTER);
        // R3: the west entrance is the river landing - landing stages across the shallows to the seawall's stairs
        for (int y = 0; y < c.height; y += 5) {
            c.rect(3, y, 4, y, clear(0).and(PAVEMENT));
        }
        entrances(c, 3, "West landing", "East promenade");
    }

    /**
     * Class 4 multi-format, Defiance Arena: a vast coliseum floor in sections. Section walls (hardened, two floors)
     * split it into a 3x3 grid with wide gaps; eight deployment zones: west and east (team bouts, zones 1-2), north
     * and south (3-4), and the four corner pens (5-8), so a grand melee of up to eight (more share pens) starts apart.
     */
    static void defiance(Canvas c) {
        c.all(PAVEMENT);
        int w = c.width;
        int h = c.height;
        // section walls: two east-west and two north-south, each broken into three spans
        for (int y : new int[] { h / 3, (2 * h) / 3 }) {
            c.rect(3, y, w - 4, y, (cv, x, yy) -> {
                int span = (x - 3) % 11;
                if ((span > 1) && (span < 8)) {
                    building(4, 2).apply(cv, x, yy);
                }
            });
        }
        for (int x : new int[] { w / 3, (2 * w) / 3 }) {
            c.rect(x, 3, x, h - 4, (cv, xx, y) -> {
                int span = (y - 3) % 7;
                if ((span > 1) && (span < 5)) {
                    building(4, 2).apply(cv, xx, y);
                }
            });
        }
        // the crowd's hazards: a few rubble drifts by the walls
        c.scatter(3, 3, w - 4, h - 4, 0.03, rubble(1));
        // zones: the west/east gates for team bouts, north/south, and the corner pens for a melee
        c.rect(0, 5, 1, h - 6, zone(1));
        c.rect(w - 2, 5, w - 1, h - 6, zone(2));
        c.rect(5, 0, w - 6, 1, zone(3));
        c.rect(5, h - 2, w - 6, h - 1, zone(4));
        c.rect(0, 0, 3, 3, zone(5));
        c.rect(w - 4, 0, w - 1, 3, zone(6));
        c.rect(0, h - 4, 3, h - 1, zone(7));
        c.rect(w - 4, h - 4, w - 1, h - 1, zone(8));
        c.zoneLabels.put(1, "West gate");
        c.zoneLabels.put(2, "East gate");
        c.zoneLabels.put(3, "North gate");
        c.zoneLabels.put(4, "South gate");
        c.zoneLabels.put(5, "Northwest pen");
        c.zoneLabels.put(6, "Northeast pen");
        c.zoneLabels.put(7, "Southwest pen");
        c.zoneLabels.put(8, "Southeast pen");
    }

    /** Defiance Arena's zones for a free-for-all, in side order (a, b, c, ...), the pens and gates round the floor. */
    static final List<Integer> DEFIANCE_FFA_ZONES = List.of(5, 8, 6, 7, 1, 2, 3, 4);

    // -----------------------------------------------------------------------------------------------------------------
    // Painting, saving and the map
    // -----------------------------------------------------------------------------------------------------------------

    /** Paints a generated arena's canvas (deterministic: the arena's seed). */
    public static Canvas paint(Arena arena) {
        if (!arena.generated()) {
            throw new IllegalArgumentException(arena.name() + " is a stock board");
        }
        Canvas canvas = new Canvas(arena.width(), arena.height(), arena.seed());
        arena.painter().accept(canvas);
        return canvas;
    }

    /** The engine's board for a painted canvas: bridge exits worked out, zones as deployment-zone terrain. */
    public static Board toBoard(Arena arena, Canvas c) {
        Hex[] hexes = new Hex[c.width * c.height];
        for (int y = 0; y < c.height; y++) {
            for (int x = 0; x < c.width; x++) {
                Map<String, String> terrain = new LinkedHashMap<>(c.at(x, y));
                if (terrain.containsKey("bridge")) {
                    terrain.put("bridge", "1:" + bridgeExits(c, x, y));
                }
                if (c.zones[x][y] != 0) {
                    terrain.put("deployment_zone", "1:" + c.zones[x][y]);
                }
                StringBuilder text = new StringBuilder();
                terrain.forEach((type, value) -> {
                    if (!text.isEmpty()) {
                        text.append(';');
                    }
                    text.append(type).append(':').append(value);
                });
                hexes[(y * c.width) + x] = new Hex(c.level[x][y], text.toString(), c.theme, new Coords(x, y));
            }
        }
        Board board = new Board(c.width, c.height, hexes);
        board.addTag("Arena");
        board.addTag("Solaris VII");
        return board;
    }

    /**
     * A bridge deck's exits: to each neighbouring deck, and to each neighbour a 'Mech can stand on at the deck's
     * ends (dry or wading ground), never sideways into deep water.
     */
    static int bridgeExits(Canvas c, int x, int y) {
        int exits = 0;
        Coords here = new Coords(x, y);
        for (int dir = 0; dir < 6; dir++) {
            Coords next = here.translated(dir);
            int nx = next.getX();
            int ny = next.getY();
            if (!c.in(nx, ny)) {
                continue;
            }
            if (c.has(nx, ny, "bridge") || ((c.depth(nx, ny) == 0) && !c.has(nx, ny, "building"))) {
                exits |= 1 << dir;
            }
        }
        return exits;
    }

    /** The board file's text: our header, then the engine's own save (no MegaMek Data licence header: ours). */
    public static String boardText(Arena arena, Board board) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        board.save(out, false);
        String header = String.join("\n",
              "# Solaris VII arena board: " + arena.name() + " (" + arena.district() + ", Class " + arena.arenaClass()
                    + (arena.multiFormat() ? ", multi-format" : "") + ")",
              "# Theme (design doc §10, canon): " + arena.theme(),
              "# Board: " + description(arena),
              "# An original first-pass board drawn by megamek.gateway.S7ArenaBoards for the Solaris VII campaign;",
              "# not derived from any MegaMek Data board. Size, terrain mix, zones and seed: " + FLAG + "; entrances:",
              "# zone 1 west, zone 2 east, zone 3 north, zone 4 south.",
              "# Regenerate: ./gradlew :megamek:generateS7ArenaBoards. To keep a hand edit, change the next line's",
              "# \"s7-generated\" to \"s7-hand-edited\".",
              GENERATED + arena.key() + " seed " + arena.seed(),
              "");
        return header + out.toString(StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    /** The arena-to-board map: the 25 arenas, their boards, sizes and zones, as JSON the manager reads. */
    public static String mapJson(File boardsDir) throws IOException {
        List<Map<String, Object>> arenas = new ArrayList<>();
        for (Arena arena : ARENAS) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", arena.key());
            entry.put("name", arena.name());
            entry.put("district", arena.district());
            entry.put("arenaClass", arena.arenaClass());
            entry.put("multiFormat", arena.multiFormat());
            entry.put("source", arena.generated() ? "generated" : "stock");
            entry.put("board", arena.board());
            entry.put("boardTiles", arena.tiles().isEmpty() ? null : ordered("cols", arena.tileCols(), "boards",
                  arena.tiles()));
            int[] size = arena.generated() ? new int[] { arena.width(), arena.height() } : stockSize(arena, boardsDir);
            entry.put("width", size[0]);
            entry.put("height", size[1]);
            List<Map<String, Object>> zones = new ArrayList<>();
            List<Integer> teamZones = null;
            List<Integer> ffaZones = List.of();
            if (arena.generated()) {
                Canvas canvas = paint(arena);
                canvas.zoneLabels.forEach((id, label) -> {
                    int hexes = 0;
                    for (int x = 0; x < canvas.width; x++) {
                        for (int y = 0; y < canvas.height; y++) {
                            hexes += ((canvas.zones[x][y] & (1 << (id - 1))) != 0) ? 1 : 0;
                        }
                    }
                    zones.add(ordered("id", id, "label", label, "hexes", hexes));
                });
                teamZones = List.of(WEST, EAST);
                ffaZones = arena.multiFormat() ? DEFIANCE_FFA_ZONES : FOUR_SIDED_FFA_ZONES;
            }
            entry.put("zones", zones);
            entry.put("teamZones", teamZones);
            entry.put("northSouthZones", arena.generated() ? List.of(NORTH, SOUTH) : null);
            entry.put("ffaZones", ffaZones);
            Start start = start(arena);
            List<Map<String, Object>> entrances = new ArrayList<>();
            for (Entrance e : start.entrances()) {
                entrances.add(ordered("label", e.label(), "edge", e.edge(), "zone", e.zone(), "mouth",
                      (e.mouth() == null) ? null : e.mouth().getBoardNum()));
            }
            entry.put("start", ordered("rule", start.rule().json(), "entrances", entrances, "note", start.note(),
                  "cite", start.cite(), "flag", start.flag()));
            entry.put("seed", arena.generated() ? arena.seed() : null);
            entry.put("description", description(arena));
            entry.put("flag", arena.generated() ? FLAG : (arena.tiles().isEmpty() ? null : FLAG));
            arenas.add(entry);
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("version", MAP_VERSION);
        map.put("note", "The 25 Solaris City arenas (design doc §10) and their MegaMek boards: the five Class 5 mains on "
              + "their canonical stock boards, the other twenty on the campaign's own generated boards (pack \"" + PACK
              + "\"). Every generated board has four entrances: zone 1 west, 2 east, 3 north, 4 south. teamZones = a "
              + "two-sided bout's west/east pair (side A, side B), northSouthZones its north/south pair; ffaZones = a "
              + "free-for-all's zones in side order (round all four; Defiance's pens, then its gates). start = how the "
              + "arena seats its sides: its rule (entrances | ends | ramps | random), its entrances in side order (a "
              + "two-sided bout takes the first two, a free-for-all goes round them all), a note, the book and the "
              + "flag. "
              + "Ishiyama's tiles are a fresh random layout per bout and its combatants start at random (Player's Book "
              + "p.54). Generated by megamek.gateway.S7ArenaBoards; " + FLAG + " for every generated board.");
        map.put("arenas", arenas);
        return new com.fasterxml.jackson.databind.ObjectMapper().writerWithDefaultPrettyPrinter()
              .writeValueAsString(map).replace("\r\n", "\n") + "\n";
    }

    /** A JSON object with its keys in the order given (Map.of has none). */
    static Map<String, Object> ordered(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /**
     * A text picture of a painted board, one character per hex (odd columns shifted half a row, as on the map): '#'
     * building, '~' deep water, '-' shallow water, '=' bridge, '%' woods, ':' rubble or rough, '!' magma or fuel tank,
     * '+' industrial, '.' paved, ' ' bare ground; digits are elevation above 0 where nothing else shows; a zone hex
     * is upper-case 'W'/'E'/'N'/'S' (zones 1-4, the entrances) or 'Z'.
     */
    public static String ascii(Canvas c) {
        StringBuilder out = new StringBuilder();
        for (int y = 0; y < c.height; y++) {
            StringBuilder even = new StringBuilder();
            StringBuilder odd = new StringBuilder();
            for (int x = 0; x < c.width; x++) {
                char ch = glyph(c, x, y);
                (((x % 2) == 0) ? even : odd).append(ch).append(' ');
                (((x % 2) == 0) ? odd : even).append("  ");
            }
            out.append(even).append('\n').append(odd).append('\n');
        }
        return out.toString();
    }

    private static char glyph(Canvas c, int x, int y) {
        Map<String, String> hex = c.at(x, y);
        if ((c.zones[x][y] & 1) != 0) {
            return 'W';
        }
        if ((c.zones[x][y] & 2) != 0) {
            return 'E';
        }
        if ((c.zones[x][y] & 4) != 0) {
            return 'N';
        }
        if ((c.zones[x][y] & 8) != 0) {
            return 'S';
        }
        if (c.zones[x][y] != 0) {
            return 'Z';
        }
        if (hex.containsKey("bridge")) {
            return '=';
        }
        if (hex.containsKey("building")) {
            return '#';
        }
        if (hex.containsKey("magma") || hex.containsKey("fuel_tank")) {
            return '!';
        }
        if (c.depth(x, y) >= 2) {
            return '~';
        }
        if (hex.containsKey("water")) {
            return '-';
        }
        if (hex.containsKey("woods")) {
            return '%';
        }
        if (hex.containsKey("rubble") || hex.containsKey("rough")) {
            return ':';
        }
        if (hex.containsKey("industrial")) {
            return '+';
        }
        if (c.level[x][y] != 0) {
            return (c.level[x][y] < 0) ? 'v' : (char) ('0' + Math.min(9, c.level[x][y]));
        }
        return hex.containsKey("pavement") || hex.containsKey("road") ? '.' : ' ';
    }

    /** A stock board's size, read from its file's {@code size} line (the tiles: their assembled size). */
    static int[] stockSize(Arena arena, File boardsDir) throws IOException {
        List<String> files = arena.tiles().isEmpty() ? List.of(arena.stock()) : arena.tiles();
        int[] first = sizeLine(new File(boardsDir, files.getFirst()));
        if (arena.tiles().isEmpty()) {
            return first;
        }
        int rows = files.size() / arena.tileCols();
        return new int[] { first[0] * arena.tileCols(), first[1] * rows };
    }

    static int[] sizeLine(File board) throws IOException {
        for (String line : Files.readAllLines(board.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("size ")) {
                String[] parts = line.trim().split("\\s+");
                return new int[] { Integer.parseInt(parts[1]), Integer.parseInt(parts[2]) };
            }
        }
        throw new IOException("No size line in " + board);
    }

    /** Whether a board file on disk was hand-edited (its header says so): the generator then leaves it alone. */
    static boolean handEdited(File file) throws IOException {
        return file.isFile() && Files.readAllLines(file.toPath(), StandardCharsets.UTF_8).stream()
              .anyMatch(line -> line.startsWith(HAND_EDITED));
    }

    /**
     * Writes the generated boards into {@code <out>/Solaris VII Arenas/} and the map into {@code <out>/}.
     * Arguments: {@code --out DIR} (default {@code gateway/boards}), {@code --stock DIR} (MegaMek's boards directory,
     * for the mains' sizes; default {@code data/boards}), {@code --force} (also rewrite hand-edited boards), and
     * optionally arena keys (default: all twenty).
     */
    public static void main(String[] args) throws IOException {
        File out = new File("gateway/boards");
        File stock = new File("data/boards");
        boolean force = false;
        boolean preview = false;
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = new File(args[++i]);
                case "--stock" -> stock = new File(args[++i]);
                case "--force" -> force = true;
                case "--ascii" -> preview = true;
                default -> keys.add(args[i]);
            }
        }
        File pack = new File(out, PACK);
        Files.createDirectories(pack.toPath());
        for (Arena arena : ARENAS) {
            if (!arena.generated() || (!keys.isEmpty() && !keys.contains(arena.key()))) {
                continue;
            }
            if (preview) {
                System.out.println(arena.name() + " (" + arena.width() + "x" + arena.height() + ")\n"
                      + ascii(paint(arena)));
                continue;
            }
            File file = new File(out, arena.board());
            if (!force && handEdited(file)) {
                System.out.println("Kept (hand-edited): " + file);
                continue;
            }
            Board board = toBoard(arena, paint(arena));
            List<String> errors = new ArrayList<>();
            if (!board.isValid(errors)) {
                throw new IllegalStateException(arena.name() + " is not a valid board: " + errors);
            }
            Files.writeString(file.toPath(), boardText(arena, board), StandardCharsets.UTF_8);
            System.out.println("Wrote " + file);
        }
        if (preview) {
            return;
        }
        File map = new File(out, MAP_FILE);
        Files.writeString(map.toPath(), mapJson(stock), StandardCharsets.UTF_8);
        System.out.println("Wrote " + map);
    }
}
