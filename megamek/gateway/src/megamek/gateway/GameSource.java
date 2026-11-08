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

import jakarta.annotation.Nullable;
import megamek.common.game.Game;

/**
 * Where a {@link GameBridge} reads its game from: the server's authoritative game (the omniscient spectator view), or
 * a seated player's own client-side copy, which the server has already filtered for that player.
 */
interface GameSource {

    /** @return the game to read now; it may be replaced over time (savegame load, reset), or null if there is none */
    @Nullable Game currentGame();

    /** Runs {@code action} while the game cannot change. */
    void runLocked(Runnable action);

    /** @return the id of the game being played, as spectators and players should see it */
    default String gameId(Game game) {
        return game.getUUIDString();
    }

    /**
     * @return true when this is the server's own game; false for a client-side copy, whose reports have lost their
     *       (transient) subjects
     */
    default boolean isServerGame() {
        return true;
    }

    /** A short name for logs and thread names. */
    String name();
}
