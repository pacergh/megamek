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
package megamek.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Autosave names must be unique without ever looping: a second autosave of the same round in the same second (two games
 * on one server, back-to-back test games) used to spin forever on the taken name while holding the server lock.
 */
class AutosaveServiceTest {

    @Test
    void aFreeNameIsUsedAsIs() {
        assertEquals("Round-3-autosave_2026-11-08_01-02-03.sav.gz",
              AutosaveService.uniqueFileName(3, "_2026-11-08_01-02-03", List.of("Round-2-autosave_x.sav.gz")));
    }

    @Test
    @Timeout(5)
    void aTakenNameGetsACounterInsteadOfLoopingForever() {
        List<String> taken = List.of("Round-0-autosave_2026-11-08_00-25-09.sav.gz",
              "ROUND-0-AUTOSAVE_2026-11-08_00-25-09-2.SAV.GZ");
        assertEquals("Round-0-autosave_2026-11-08_00-25-09-3.sav.gz",
              AutosaveService.uniqueFileName(0, "_2026-11-08_00-25-09", taken));
    }
}
