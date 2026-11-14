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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;

import megamek.common.CriticalSlot;
import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.scenario.ScenarioLoader;
import megamek.common.units.Entity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The campaign manager's Run L5: a 'Mech it tracks as damaged and unrepaired enters its next bout damaged. The
 * manager writes the damage into the scenario with MegaMek's own MMS v2 unit keys ({@code remaining:} armor and
 * internal per location, a rear location as its abbreviation + "R", {@code crits:} 1-based slots), so no contract
 * changes: the sidecar stays {@code s7.scenario-input/2}. The fixture is the manager's generator output,
 * byte-identical to its tests/fixtures/s7-sample-bout-damaged/.
 */
class S7DamagedBoutTest {

    static final File DAMAGED_DIR = new File("gateway/scenarios/s7-sample-bout-damaged");
    static final File DAMAGED_MMS = new File(DAMAGED_DIR, "scenario.mms");
    static final File DAMAGED_INPUT = new File(DAMAGED_DIR, S7ScenarioInput.SIDECAR_NAME);

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    /** The Wolverine (101) as the manager tracks it: LA armor 4 left, RT armor gone and structure 9, CT rear 3, an engine crit. */
    static void assertWolverineDamaged(Entity wolverine) {
        int la = wolverine.getLocationFromAbbr("LA");
        int rt = wolverine.getLocationFromAbbr("RT");
        int ct = wolverine.getLocationFromAbbr("CT");
        assertEquals(4, wolverine.getArmor(la));
        assertEquals(0, wolverine.getArmor(rt));
        assertEquals(9, wolverine.getInternal(rt));
        assertTrue(wolverine.getInternal(rt) < wolverine.getOInternal(rt));
        assertEquals(3, wolverine.getArmor(ct, true));
        assertTrue(wolverine.getArmor(ct, true) < wolverine.getOArmor(ct, true));
        CriticalSlot engine = wolverine.getCritical(ct, 1);
        assertEquals(CriticalSlot.TYPE_SYSTEM, engine.getType());
        assertTrue(engine.isHit(), "the tracked engine crit (CT slot 2) is hit");
        // Untracked locations are whole.
        int ra = wolverine.getLocationFromAbbr("RA");
        assertEquals(wolverine.getOArmor(ra), wolverine.getArmor(ra));
        assertEquals(wolverine.getOInternal(ra), wolverine.getInternal(ra));
    }

    /** The Shadow Hawk (201) has no tracked damage: every location whole, no crit hit. */
    static void assertClean(Entity unit) {
        for (int loc = 0; loc < unit.locations(); loc++) {
            assertEquals(unit.getOArmor(loc), unit.getArmor(loc), unit.getLocationAbbr(loc) + " armor");
            assertEquals(unit.getOInternal(loc), unit.getInternal(loc), unit.getLocationAbbr(loc) + " internal");
            if (unit.hasRearArmor(loc)) {
                assertEquals(unit.getOArmor(loc, true), unit.getArmor(loc, true), unit.getLocationAbbr(loc) + " rear");
            }
            for (int slot = 0; slot < unit.getNumberOfCriticalSlots(loc); slot++) {
                CriticalSlot cs = unit.getCritical(loc, slot);
                assertFalse((cs != null) && cs.isHit(), unit.getLocationAbbr(loc) + " slot " + (slot + 1));
            }
        }
    }

    @Test
    void theTrackedDamageLoadsWithTheScenario() throws Exception {
        Game game = (Game) new ScenarioLoader(DAMAGED_MMS).load().createGame();
        assertWolverineDamaged(game.getEntity(101));
        assertClean(game.getEntity(201));
    }

    @Test
    void theSidecarIsStillScenarioInput2AndMatchesTheScenario() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(DAMAGED_INPUT);
        assertEquals("s7.scenario-input/2", input.contract());
        assertEquals(Files.readString(DAMAGED_MMS.toPath()), input.mms());
        input.checkScenario(DAMAGED_MMS);
    }
}
