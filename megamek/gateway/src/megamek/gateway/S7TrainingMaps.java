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
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * The BattleMech training simulator's map pool (design doc §13): the stock Solaris boards that are neither a City
 * main's canonical board nor a Reaches venue's, catalogued with a name, a size and a short terrain blurb, as
 * {@code gateway/boards/training-maps.json}. The campaign manager lists them and picks one, by the player's choice or
 * at random (it records which); the gateway loads whatever board the scenario-input names. Reads the boards, never
 * changes them.
 *
 * <p>The pool: the whole {@code unofficial/VictorMorson/Solaris Arena} set, and the leftovers of the official
 * {@code solaris/} pack (the twenty 15x15 Colosseum variants and Chaos Mode, the 14x14 Boreal Reach, The Factory
 * abridged). The Ishiyama 10x10 cavern tiles stay out: they are tiles to assemble, not maps.</p>
 */
public final class S7TrainingMaps {

    public static final String FILE = "training-maps.json";
    public static final String VERSION = "s7.training-maps/1";

    static final String VICTOR_MORSON = "unofficial/VictorMorson/Solaris Arena";

    /** Official {@code solaris/} boards in the pool (everything but the mains, the Reaches venues and the tiles). */
    static final Pattern SOLARIS_LEFTOVERS = Pattern.compile(
          "15x15 Colosseum\\d+\\.board|15x14 ColosseumChaosMode\\.board|14x14 BorealReach\\.board"
                + "|24x21 TheFactoryAbridged\\.board");

    private S7TrainingMaps() {}

    /** One training map: its board path, a display name, its size and a terrain blurb. */
    public record TrainingMap(String id, String board, String name, String pack, int width, int height,
          String blurb) {}

    /** The pool, read from MegaMek's boards directory, sorted by pack then name. */
    public static List<TrainingMap> catalogue(File boardsDir) throws IOException {
        List<TrainingMap> maps = new ArrayList<>();
        File victor = new File(boardsDir, VICTOR_MORSON);
        for (File file : listBoards(victor)) {
            maps.add(describe(boardsDir, VICTOR_MORSON + "/" + file.getName(), "VictorMorson Solaris Arena"));
        }
        for (File file : listBoards(new File(boardsDir, "solaris"))) {
            if (SOLARIS_LEFTOVERS.matcher(file.getName()).matches()) {
                maps.add(describe(boardsDir, "solaris/" + file.getName(), "Solaris (official)"));
            }
        }
        maps.sort(Comparator.comparing(TrainingMap::pack).reversed().thenComparing(TrainingMap::name));
        return maps;
    }

    private static List<File> listBoards(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".board"));
        if (files == null) {
            return List.of();
        }
        List<File> list = new ArrayList<>(List.of(files));
        list.sort(Comparator.comparing(File::getName));
        return list;
    }

    /** "SOLARIS ARENA - The Pit v2.board" -> "The Pit v2"; "15x15 Colosseum07.board" -> "Colosseum 07". */
    static String displayName(String fileName) {
        String name = fileName.replaceFirst("\\.board$", "").replaceFirst("^SOLARIS ARENA - ", "")
              .replaceFirst("^\\d+x\\d+ ", "");
        name = name.replace("Labryinth", "Labyrinth").replace("Pirannha", "Piranha").replace("KingOfTheHill",
              "King of the Hill");
        Matcher numbered = Pattern.compile("^(Colosseum)(\\d+)$").matcher(name);
        if (numbered.matches()) {
            return numbered.group(1) + " " + numbered.group(2);
        }
        return name.replace("ColosseumChaosMode", "Colosseum: Chaos Mode").replace("BorealReach", "Boreal Reach")
              .replace("TheFactoryAbridged", "The Factory (abridged)").replace("HotterThanHell", "Hotter Than Hell")
              .replace("UpHillBattle", "Uphill Battle");
    }

    /** The terrain words a blurb uses, by MegaMek terrain name. */
    static final Map<String, String> WORDS = Map.ofEntries(Map.entry("woods", "woods"), Map.entry("jungle", "jungle"),
          Map.entry("water", "water"), Map.entry("building", "buildings"), Map.entry("rubble", "rubble"),
          Map.entry("rough", "rough ground"), Map.entry("road", "roads"), Map.entry("pavement", "pavement"),
          Map.entry("bridge", "bridges"), Map.entry("magma", "magma"), Map.entry("swamp", "swamp"),
          Map.entry("mud", "mud"), Map.entry("ice", "ice"), Map.entry("fire", "fire"), Map.entry("smoke", "smoke"),
          Map.entry("industrial", "industrial zones"), Map.entry("fuel_tank", "fuel tanks"),
          Map.entry("hazardous_liquid", "hazardous pools"), Map.entry("geyser", "geysers"),
          Map.entry("solaris_elevator", "arena elevators"), Map.entry("ultra_sublevel", "deep pits"),
          Map.entry("fortified", "fortifications"), Map.entry("rapids", "rapids"), Map.entry("sand", "sand"),
          Map.entry("impassable", "walls"), Map.entry("cliff_top", "cliffs"));

    /** Size, then the terrains covering the most hexes (and the elevation spread), from the board file's text. */
    static TrainingMap describe(File boardsDir, String path, String pack) throws IOException {
        File file = new File(boardsDir, path);
        int width = 0;
        int height = 0;
        Map<String, Integer> counts = new TreeMap<>();
        int minLevel = Integer.MAX_VALUE;
        int maxLevel = Integer.MIN_VALUE;
        Pattern hex = Pattern.compile("^hex \\d+ (-?\\d+) \"([^\"]*)\"");
        for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("size ")) {
                String[] parts = line.trim().split("\\s+");
                width = Integer.parseInt(parts[1]);
                height = Integer.parseInt(parts[2]);
            }
            Matcher m = hex.matcher(line);
            if (m.find()) {
                int level = Integer.parseInt(m.group(1));
                minLevel = Math.min(minLevel, level);
                maxLevel = Math.max(maxLevel, level);
                for (String terrain : m.group(2).split(";")) {
                    String type = terrain.split(":")[0];
                    if (WORDS.containsKey(type)) {
                        counts.merge(WORDS.get(type), 1, Integer::sum);
                    }
                }
            }
        }
        int threshold = Math.max(3, (width * height) / 50);
        List<String> top = counts.entrySet().stream()
              .filter(e -> e.getValue() >= threshold)
              .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
              .limit(4).map(Map.Entry::getKey).toList();
        StringBuilder blurb = new StringBuilder(width + "×" + height);
        blurb.append(top.isEmpty() ? ", open ground" : ", " + String.join(", ", top));
        if ((maxLevel - minLevel) >= 3) {
            blurb.append("; steep elevation (").append(minLevel).append(" to ").append(maxLevel).append(")");
        } else if (maxLevel > minLevel) {
            blurb.append("; gentle rises");
        } else {
            blurb.append("; flat");
        }
        String id = path.replaceFirst("\\.board$", "").toLowerCase().replaceAll("[^a-z0-9]+", "-")
              .replaceAll("(^-|-$)", "");
        return new TrainingMap(id, path, displayName(file.getName()), pack, width, height, blurb.toString());
    }

    public static String json(List<TrainingMap> maps) throws IOException {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("version", VERSION);
        doc.put("note", "The training simulator's map pool (design doc §13): stock Solaris boards that are neither a "
              + "City main's nor a Reaches venue's. Boards are referenced by path under MegaMek's boards directory, "
              + "never copied. Generated by megamek.gateway.S7TrainingMaps.");
        doc.put("maps", maps);
        return new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(doc).replace("\r\n", "\n")
              + "\n";
    }

    /** Writes {@code gateway/boards/training-maps.json}; arguments: {@code --stock DIR} {@code --out DIR}. */
    public static void main(String[] args) throws IOException {
        File stock = new File("data/boards");
        File out = new File("gateway/boards");
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--stock")) {
                stock = new File(args[++i]);
            } else if (args[i].equals("--out")) {
                out = new File(args[++i]);
            }
        }
        List<TrainingMap> maps = catalogue(stock);
        Files.createDirectories(out.toPath());
        Files.writeString(new File(out, FILE).toPath(), json(maps), StandardCharsets.UTF_8);
        System.out.println("Wrote " + maps.size() + " training maps to " + new File(out, FILE));
    }
}
