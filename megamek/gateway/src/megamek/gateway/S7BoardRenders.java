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

import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import javax.swing.JPanel;

import megamek.client.ui.clientGUI.boardview.BoardView;
import megamek.common.Configuration;
import megamek.common.board.Board;
import megamek.common.game.Game;
import megamek.common.util.ImageUtil;

/**
 * E5: PNG renders of the 25 arena boards with MegaMek's own hex tilesets, for the arena-maps PDF - the five mains'
 * stock boards, the twenty generated boards and one sample Ishiyama layout (each bout draws its own). Run headless
 * ({@code ./gradlew :megamek:renderS7ArenaBoards}, into {@code megamek/build/s7-arena-renders/}): writes {@code <arena key>.png} and
 * {@code manifest.json} (arena name to PNG, size, zoom).
 *
 * <p>The drawing is the board view's own ({@link BoardView#getEntireBoardImage}, the "save board image" path, units
 * left out). Two accommodations for running headless, neither touching how a hex is drawn: {@code
 * Component.createImage} on a component never shown returns null without a display, so the view's panel is swapped
 * for one whose {@code createImage} hands back an off-screen {@link BufferedImage}; and the tile images are decoded
 * with ImageIO ({@link #useImageIo}). Every hex, tile and shadow is still matched and drawn by MegaMek.</p>
 */
public final class S7BoardRenders {

    /** The target width (pixels): the zoom is the largest of the view's steps whose render fits it. */
    static final int TARGET_WIDTH = 1400;

    private S7BoardRenders() {}

    /** A panel whose off-screen images exist without a display. */
    static final class OffscreenPanel extends JPanel {
        @Override
        public Image createImage(int width, int height) {
            return new BufferedImage(Math.max(1, width), Math.max(1, height), BufferedImage.TYPE_INT_ARGB);
        }
    }

    /** A board, rendered by MegaMek's board view at the zoom step that fits {@code targetWidth}. */
    public static BufferedImage render(Board board, int targetWidth) throws Exception {
        Game game = new Game();
        board.setBoardId(0);
        game.setBoard(0, board);
        BoardView view = new BoardView(game, null, null, 0);
        Field panel = BoardView.class.getDeclaredField("boardPanel");
        panel.setAccessible(true);
        panel.set(view, new OffscreenPanel());
        // The view keeps its zoom centred through its scroll pane: build it (around the off-screen panel) as the
        // client does; it is never shown.
        view.getComponent(true);
        // Start at the base zoom and step out until the whole board fits the target width.
        view.zoomReset();
        BufferedImage image = view.getEntireBoardImage(true, false);
        while ((image.getWidth() > targetWidth) && (view.zoomIndex > 0)) {
            view.zoomOut();
            image = view.getEntireBoardImage(true, false);
        }
        lastZoom = view.zoomIndex;
        view.dispose();
        return opaque(image);
    }

    static int lastZoom;

    /**
     * MegaMek's own image loader (a Toolkit image, waited for by a media tracker) never finishes headless; ImageIO
     * reads the same tile files. Put an ImageIO loader first, for this run only: every tile is still MegaMek's own,
     * matched and drawn by its tileset and board view (an animated tile shows its first frame).
     */
    @SuppressWarnings("removal")
    static void useImageIo() {
        ImageUtil.addImageLoader(fileName -> {
            try {
                File file = new File(fileName);
                return file.isFile() ? ImageIO.read(file) : null;
            } catch (IOException e) {
                return null;
            }
        });
    }

    /** The render on a solid backdrop (the view leaves the corners outside the hex grid transparent). */
    static BufferedImage opaque(BufferedImage image) {
        BufferedImage out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = out.createGraphics();
        g.setColor(new java.awt.Color(0x20, 0x22, 0x26));
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return out;
    }

    /** An arena's board as the gateway would load it (Ishiyama: a sample layout of its tiles). */
    static Board boardOf(S7ArenaBoards.Arena arena, File boardsDir) {
        if (arena.key().equals("ishiyama")) {
            return S7Boards.assemble(S7Ishiyama.layout("sample-layout", S7Ishiyama.tileSet(boardsDir)), S7Ishiyama.COLS);
        }
        Board board = new Board();
        board.load(new File(boardsDir, arena.board()));
        return board;
    }

    /**
     * Arguments: {@code --out DIR} (default {@code build/s7-arena-renders}), {@code --width N} (default {@value #TARGET_WIDTH}), and optionally
     * arena keys (default: all 25).
     */
    public static void main(String[] args) throws Exception {
        try {
            run(args);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
        System.exit(0);
    }

    static void run(String[] args) throws Exception {
        useImageIo();
        File out = new File("build/s7-arena-renders");
        int width = TARGET_WIDTH;
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--out" -> out = new File(args[++i]);
                case "--width" -> width = Integer.parseInt(args[++i]);
                default -> keys.add(args[i]);
            }
        }
        Files.createDirectories(out.toPath());
        File boardsDir = Configuration.boardsDir();
        List<Map<String, Object>> manifest = new ArrayList<>();
        for (S7ArenaBoards.Arena arena : S7ArenaBoards.ARENAS) {
            if (!keys.isEmpty() && !keys.contains(arena.key())) {
                continue;
            }
            Board board = boardOf(arena, boardsDir);
            BufferedImage image = render(board, width);
            File png = new File(out, arena.key() + ".png");
            ImageIO.write(image, "png", png);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("key", arena.key());
            entry.put("name", arena.name());
            entry.put("district", arena.district());
            entry.put("arenaClass", arena.arenaClass());
            entry.put("png", png.getName());
            entry.put("board", arena.key().equals("ishiyama") ? "sample layout of the Ishiyama tiles (drawn per bout)"
                  : arena.board());
            entry.put("hexes", board.getWidth() + "x" + board.getHeight());
            entry.put("pixels", image.getWidth() + "x" + image.getHeight());
            entry.put("zoomStep", lastZoom);
            entry.put("source", arena.generated() ? "generated" : "stock");
            if (arena.key().equals("ishiyama")) {
                entry.put("note", "One sample layout: each bout assembles its own from the Ishiyama tile set");
            }
            manifest.add(entry);
            System.out.printf("%s: %s (%dx%d hexes) -> %s %dx%d px%n", arena.key(), arena.name(), board.getWidth(),
                  board.getHeight(), png, image.getWidth(), image.getHeight());
        }
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("note", "Tileset renders of the Solaris VII arena boards by MegaMek's board view "
              + "(megamek.gateway.S7BoardRenders; ./gradlew :megamek:renderS7ArenaBoards). Units and deployment zones "
              + "are not drawn. The tilesets and stock boards are MegaMek Data (CC BY-NC-SA 4.0).");
        doc.put("arenas", manifest);
        Files.writeString(new File(out, "manifest.json").toPath(), new com.fasterxml.jackson.databind.ObjectMapper()
              .writerWithDefaultPrettyPrinter().writeValueAsString(doc) + "\n", StandardCharsets.UTF_8);
        System.out.println("Wrote " + new File(out, "manifest.json"));
    }
}
