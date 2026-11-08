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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;
import megamek.client.ui.tileset.MekTileset;
import megamek.common.Configuration;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * MegaMek's unit icons for the web client, read at runtime from the operator's own MegaMek data (the
 * {@code images/units} directory of mm-data) and never bundled into the gateway or the client. The icon for a unit is
 * chosen exactly as the Java client chooses it, by the engine's {@link MekTileset} rules in {@code mekset.txt}
 * (exact name, then chassis, then the type/weight default).
 *
 * <p>The art is licensed CC BY-NC-SA 4.0 (see {@code LICENSE.assets}). The gateway only serves files that an icon
 * lookup resolved to, inside the art directory, and publishes the artists' credits and the license notice at
 * {@value #CREDITS_PATH}; the web client shows the attribution whenever icons are on. A unit without an icon file
 * (embedded icons, a missing file) gets none, and the client draws its glyph token instead.</p>
 */
public final class UnitArt {
    private static final MMLogger LOGGER = MMLogger.create(UnitArt.class);

    public static final String PATH = "/art/units/";
    public static final String CREDITS_PATH = "/art/credits";
    public static final String ENV_DIR = "MEGAMEK_UNIT_ART_DIR";
    public static final String LICENSE = "CC BY-NC-SA 4.0";
    public static final String LICENSE_URL = "https://creativecommons.org/licenses/by-nc-sa/4.0/";
    public static final String SOURCE_URL = "https://github.com/MegaMek/mm-data";
    static final String MEKSET = "mekset.txt";

    private static volatile @Nullable UnitArt current;

    private final Path dir;
    private final MekTileset tileset;
    private final List<String> credits;
    /** Image file named in mekset.txt -> its URL path (empty: no usable file). */
    private final Map<String, Optional<String>> urls = new ConcurrentHashMap<>();
    /** Path below {@link #PATH} -> file: the only files the gateway serves. */
    private final Map<String, Path> served = new ConcurrentHashMap<>();

    private UnitArt(Path dir, MekTileset tileset, List<String> credits) {
        this.dir = dir;
        this.tileset = tileset;
        this.credits = List.copyOf(credits);
    }

    /** Reads {@code mekset.txt} (and its includes) from an {@code images/units} directory. */
    public static UnitArt load(File directory) throws IOException {
        Path dir = directory.toPath().toRealPath();
        Path mekset = dir.resolve(MEKSET);
        if (!Files.isRegularFile(mekset)) {
            throw new IOException("No " + MEKSET + " in " + dir);
        }
        MekTileset tileset = new MekTileset(dir.toFile());
        tileset.loadFromFile(MEKSET);
        return new UnitArt(dir, tileset, readCredits(mekset));
    }

    /**
     * The art directory the operator asked for: {@code --unit-art DIR}, else {@value #ENV_DIR}, else the engine's own
     * {@code data/images/units} when it holds a mekset. Null when there is none (icons off, glyph tokens only).
     */
    public static @Nullable File locate(@Nullable File explicit, Map<String, String> env) {
        if (explicit != null) {
            return explicit;
        }
        String fromEnv = env.get(ENV_DIR);
        if ((fromEnv != null) && !fromEnv.isBlank()) {
            return new File(fromEnv.strip());
        }
        File engine = Configuration.unitImagesDir();
        return new File(engine, MEKSET).isFile() ? engine : null;
    }

    /** Makes these icons the ones the view model reports (null turns icons off). */
    public static void install(@Nullable UnitArt art) {
        current = art;
    }

    public static @Nullable UnitArt current() {
        return current;
    }

    public static boolean enabled() {
        return current != null;
    }

    /** The URL path of the entity's icon with the installed art, or null (no art, or no file for this unit). */
    public static @Nullable String iconFor(Entity entity) {
        UnitArt art = current;
        return (art == null) ? null : art.icon(entity);
    }

    @Nullable String icon(Entity entity) {
        if (entity.hasEmbeddedIcon()) {
            // A custom unit's own picture lives in its unit file, not in the art directory.
            return null;
        }
        MekTileset.MekEntry entry;
        try {
            entry = tileset.entryFor(entity, -1);
        } catch (RuntimeException e) {
            LOGGER.debug("No icon entry for {}: {}", entity.getShortNameRaw(), e.getMessage());
            return null;
        }
        if ((entry == null) || (entry.getImageFile() == null)) {
            return null;
        }
        return urls.computeIfAbsent(entry.getImageFile(), this::resolve).orElse(null);
    }

    private Optional<String> resolve(String imageFile) {
        try {
            Path file = dir.resolve(imageFile).normalize();
            if (!file.startsWith(dir) || !Files.isRegularFile(file) || !isImage(file)) {
                return Optional.empty();
            }
            Path real = file.toRealPath();
            if (!real.startsWith(dir)) {
                return Optional.empty();
            }
            String relative = dir.relativize(real).toString().replace(File.separatorChar, '/');
            served.put(relative, real);
            return Optional.of(PATH + encodePath(relative));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** The file for a request below {@link #PATH} (already URL-decoded), or null when it is not a served icon. */
    public @Nullable Path file(String relativePath) {
        return served.get(relativePath);
    }

    public List<String> credits() {
        return credits;
    }

    public Path directory() {
        return dir;
    }

    static String contentType(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".gif")) {
            return "image/gif";
        }
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        return "image/png";
    }

    private static boolean isImage(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".png") || name.endsWith(".gif") || name.endsWith(".jpg") || name.endsWith(".jpeg");
    }

    private static String encodePath(String relative) {
        List<String> segments = new ArrayList<>();
        for (String segment : relative.split("/")) {
            segments.add(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return String.join("/", segments);
    }

    /** The "# Credits:" comment block at the top of mekset.txt: one artist per line. */
    static List<String> readCredits(Path mekset) throws IOException {
        List<String> credits = new ArrayList<>();
        boolean inCredits = false;
        for (String line : Files.readAllLines(mekset, StandardCharsets.UTF_8)) {
            String text = line.strip();
            if (!inCredits) {
                inCredits = text.equalsIgnoreCase("# Credits:");
                continue;
            }
            if (!text.startsWith("#")) {
                break;
            }
            String name = withoutEmail(text.substring(1).strip());
            if (!name.isEmpty()) {
                credits.add(name);
            }
        }
        return credits;
    }

    private static final Pattern EMAIL = Pattern.compile("([\\w.+-]+)@[\\w.-]+");

    /**
     * Credits name people, not addresses: an e-mail address that is the whole credit becomes its user name, one
     * next to a name is dropped.
     */
    static String withoutEmail(String credit) {
        Matcher whole = EMAIL.matcher(credit);
        if (whole.matches()) {
            return whole.group(1);
        }
        return EMAIL.matcher(credit).replaceAll("").replaceAll("\\s{2,}", " ").strip();
    }

    /** The attribution page: who made the art, its license, where it comes from, and how it is shown here. */
    public String creditsHtml() {
        StringBuilder html = new StringBuilder();
        html.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
              .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
              .append("<title>Unit art credits</title><style>")
              .append("body{font:15px/1.5 system-ui,sans-serif;max-width:46rem;margin:2rem auto;padding:0 1rem;")
              .append("background:#16191d;color:#e4e6e9}a{color:#8cc4ff}h1{font-size:1.4rem}")
              .append("ul{columns:2;padding-left:1.2rem}li{break-inside:avoid}</style></head><body>")
              .append("<h1>Unit art</h1>")
              .append("<p>The unit icons on the board are MegaMek's unit images, made by the MegaMek project's ")
              .append("artists and contributors, credited below as they are in MegaMek's <code>mekset.txt</code>. ")
              .append("They are read from this server operator's copy of the MegaMek data (<a href=\"")
              .append(SOURCE_URL).append("\">mm-data</a>, <code>images/units</code>).</p>")
              .append("<p><strong>License:</strong> <a href=\"").append(LICENSE_URL).append("\">")
              .append("Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International (")
              .append(LICENSE).append(")</a>. Used here for a <strong>non-commercial</strong> fan project. ")
              .append("If you adapt this art, you must share your adaptation under the same license.</p>")
              .append("<p><strong>Changes:</strong> the images are shown scaled to the token size and tinted with ")
              .append("the owning player's colour, as MegaMek itself displays them; they are not otherwise ")
              .append("modified. The art is provided as is, without warranties.</p>")
              .append("<h2>Artists</h2><ul>");
        for (String name : credits) {
            html.append("<li>").append(escape(name)).append("</li>");
        }
        html.append("</ul><p>MechWarrior, BattleMech, 'Mech and AeroTech are registered trademarks of The Topps ")
              .append("Company, Inc. MegaMek is an unofficial fan work, not affiliated with or endorsed by Microsoft, ")
              .append("The Topps Company or Catalyst Game Labs.</p></body></html>");
        return html.toString();
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
