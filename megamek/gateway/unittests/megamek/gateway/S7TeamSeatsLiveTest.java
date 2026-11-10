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

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** P5, live: a 2v2 at The Sortek - one human a side (Kai, Dex), Princess flying Mara and Ivo - and a watcher. */
class S7TeamSeatsLiveTest {

    @TempDir
    Path temp;

    @Test
    @Timeout(value = 16, unit = TimeUnit.MINUTES)
    void twoHumansAndTwoPrincessFightATeamBoutWhileAWatcherWatches() throws Exception {
        S7SeatedLiveBouts.Played played = S7SeatedLiveBouts.play(temp, "s7-live-2v2-sortek",
              List.of("Blackhearts: Kai Vance", "Starlight Racers: Dex Orlov"));
        S7SeatedLiveBouts.assertPlayed(played);
        assertEquals(List.of("Blackhearts: Mara Quist", "Starlight Racers: Ivo Brandt"), played.princess());
        assertEquals(4, played.result().get("units").size());
    }
}
