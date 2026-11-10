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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;

import megamek.common.Configuration;
import megamek.common.board.Board;
import org.junit.jupiter.api.Test;

/**
 * E5: the tileset render of an arena board is MegaMek's board view drawing real tiles headless - sized to the target
 * width, and not MegaMek's "image failed" placeholder (a red cross on white) anywhere in the middle of the board.
 */
class S7BoardRendersTest {

    @Test
    void theRenderIsTheBoardViewsOwnTilesHeadless() throws Exception {
        S7BoardRenders.useImageIo();
        Board board = S7BoardRenders.boardOf(S7ArenaBoards.arena("piers"), Configuration.boardsDir());
        BufferedImage image = S7BoardRenders.render(board, S7BoardRenders.TARGET_WIDTH);
        assertTrue(image.getWidth() <= S7BoardRenders.TARGET_WIDTH, "fits the target width: " + image.getWidth());
        assertTrue(image.getWidth() > 900, "legible, not a thumbnail: " + image.getWidth());
        int white = 0;
        int red = 0;
        int samples = 0;
        for (int y = image.getHeight() / 4; y < (3 * image.getHeight()) / 4; y += 7) {
            for (int x = image.getWidth() / 4; x < (3 * image.getWidth()) / 4; x += 7) {
                int rgb = image.getRGB(x, y) & 0xffffff;
                white += (rgb == 0xffffff) ? 1 : 0;
                red += (rgb == 0xff0000) ? 1 : 0;
                samples++;
            }
        }
        assertTrue(white < samples / 20, "mostly tile art, not the white placeholder: " + white + "/" + samples);
        assertEquals(0, red, "no red placeholder crosses");
    }
}
