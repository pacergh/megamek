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
 */

package megamek.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import megamek.gateway.ViewModel.EventView;
import org.junit.jupiter.api.Test;

/** Critical events read from report lines by message id, attributed to their unit (protocol 0.8). */
class EventExtractorTest {

    private static AttackExtractor.Line line(int id, String html) {
        return new AttackExtractor.Line(id, -1, html);
    }

    private static String unit(int id, String name) {
        return "<span class='entity-name' data-entity-id='" + id + "'>" + name + "</span>";
    }

    @Test
    void eventsAreKindedAndBelongToTheUnitLastNamed() {
        List<EventView> events = EventExtractor.extract(4, List.of(
              line(6065, unit(202, "Atlas") + " takes 12 damage to LT."),
              line(6115, "<b>Left Torso destroyed</b>"),
              line(6120, "<b>LIMB BLOWN OFF</b> Left Arm blown off."),
              line(6390, "*** AC/20 Ammo EXPLODES! 100 DAMAGE! ***"),
              line(5060, unit(101, "Archer") + " needs 4, rolls 2 : shuts down."),
              line(5060, unit(101, "Archer") + " needs 4, rolls 9 : avoids shutdown."),
              line(6025, unit(101, "Archer") + " (Natasha) takes 1 damage (2 total hits)."),
              line(6030, "Natasha needs 3, rolls 2 : blacks out."),
              line(6365, "*** " + unit(202, "Atlas") + " DESTROYED by ammunition explosion! ***"),
              line(3155, "rolls 9 :")));
        assertEquals(List.of("section", "limb", "ammo", "shutdown", "pilot-hit", "unconscious", "destroyed"),
              events.stream().map(EventView::kind).toList());
        assertEquals(List.of(202, 202, 202, 101, 101, 101, 202), events.stream().map(EventView::unitId).toList());
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6), events.stream().map(EventView::index).toList());
        assertEquals("*** AC/20 Ammo EXPLODES! 100 DAMAGE! ***", events.get(2).text());
        assertEquals(4, events.getFirst().round());
    }

    @Test
    void minefieldReportsAreEvents() {
        // 0.9: as the engine words them (report-messages.properties 2150, 2151, 2250, 2255, 2163).
        List<EventView> events = EventExtractor.extract(2, List.of(
              line(2151, "A unit enters the Conventional minefield in hex 0708, needs 8+, rolls 9:"),
              line(2150, unit(101, "Archer") + " <B>hits</B> a mine in hex 0708."),
              line(6065, unit(101, "Archer") + " takes 5 damage to RL."),
              line(2245, unit(301, "Foot Platoon") + " attempts to clear a(n) Conventional mine in hex 0405:"),
              line(2250, unit(301, "Foot Platoon") + " needs 10, rolls 11: minefield cleared."),
              line(2255, unit(302, "Jump Platoon") + " needs 10, rolls 4: minefield is accidentally detonated!"),
              line(2163, unit(202, "Atlas") + " discovers a minefield in hex 1010 using an active probe.")));
        assertEquals(List.of("mine", "mine-cleared", "mine-accident", "mine-found"),
              events.stream().map(EventView::kind).toList());
        assertEquals(List.of(101, 301, 302, 202), events.stream().map(EventView::unitId).toList());
        assertEquals("Archer hits a mine in hex 0708.", events.getFirst().text());
    }

    @Test
    void rollsCountOnlyOnTheirOutcome() {
        assertEquals("startup", EventExtractor.kindOf(5050, "Archer needs 6, rolls 8 : successful!"));
        assertNull(EventExtractor.kindOf(5050, "Archer needs 6, rolls 3 : remains shut down."));
        assertEquals("conscious", EventExtractor.kindOf(6029, "needs 3, rolls 5 : successful!"));
        assertNull(EventExtractor.kindOf(6029, "needs 3, rolls 1 : remains unconscious."));
        assertNull(EventExtractor.kindOf(3115, "Medium Laser at Atlas"));
    }

    @Test
    void anEventBeforeAnyUnitIsNamedHasNoUnit() {
        assertNull(EventExtractor.extract(1, List.of(line(6390, "*** SRM 6 Ammo EXPLODES! 12 DAMAGE! ***")))
              .getFirst().unitId());
    }
}
