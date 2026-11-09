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

import static java.util.Map.entry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;
import megamek.gateway.ViewModel.EventView;

/**
 * Reads the current round's critical events from the engine's own reports, by message id (protocol 0.8): critical
 * hits, limbs and sections lost, ammunition explosions, heat shutdowns and restarts, pilot damage, consciousness and
 * death, units destroyed, and vehicle crew/turret/motive damage; and (0.9) minefields hit, cleared or found. Like {@link AttackExtractor}, nothing is decided
 * here: every event is a report the engine wrote.
 *
 * <p>Several of these reports carry no unit markup (the critical-hit chain, "LIMB BLOWN OFF", "EXPLODES"), and a
 * client-side copy of the game has no report subjects, so such an event belongs to the unit named most recently
 * before it — in practice the damage line ("X takes N damage to L") that caused it.</p>
 */
final class EventExtractor {

    /** Reports that are an event whatever their wording. */
    private static final Map<Integer, String> KINDS = Map.ofEntries(
          entry(6225, "crit"),          // CRITICAL HIT on <system or equipment>
          entry(6120, "limb"),          // LIMB BLOWN OFF
          entry(6330, "limb"),          // head blown off
          entry(6115, "section"),       // <location> destroyed
          entry(6390, "ammo"),          // <ammo> EXPLODES! N DAMAGE!
          entry(5055, "shutdown"),      // automatic heat shutdown
          entry(5056, "shutdown"),      // shuts down: no active pilot
          entry(5045, "startup"),       // starts up automatically
          entry(6025, "pilot-hit"),     // pilot takes N damage
          entry(6032, "unconscious"),   // blacks out
          entry(6031, "conscious"),     // regains consciousness
          entry(6026, "pilot-killed"),  // killing the pilot
          entry(6027, "pilot-killed"),  // crew member killed by a cockpit critical
          entry(5080, "pilot-killed"),  // pilot bakes to death
          entry(6365, "destroyed"),     // *** X DESTROYED by <reason>! ***
          entry(6185, "crew"),          // vehicle crew stunned
          entry(6190, "pilot-killed"),  // vehicle crew killed
          entry(6630, "turret"),        // turret blown off
          entry(6635, "turret"),        // turret jammed
          entry(6640, "turret"),        // turret locked
          entry(6470, "motive"),        // minor / moderate / heavy motive damage, immobile
          entry(6471, "motive"),
          entry(6472, "motive"),
          entry(6473, "motive"),
          // 0.9 minefields: a unit hits one, one is cleared (or blows up while being cleared), one is found
          entry(2150, "mine"),          // X hits a mine in hex H
          entry(2155, "mine"),          // X hits an inferno mine
          entry(2160, "mine"),          // X is hit by a vibrabomb attack
          entry(2560, "mine"),          // X hits an EMP mine
          entry(2580, "mine"),          // X has stepped on a tripwire
          entry(2581, "mine"),          // X has stepped on a pitfall
          entry(2158, "mine-cleared"),  // X uses a minesweeper to clear a minefield
          entry(2250, "mine-cleared"),  // needs N, rolls R: minefield cleared
          entry(2252, "mine-cleared"),  // minefield in hex H cleared (by weapon fire)
          entry(2251, "mine-cleared"),  // minefield in hex H has its density reduced
          entry(2255, "mine-accident"), // needs N, rolls R: minefield is accidentally detonated
          entry(2120, "mine-found"),    // X discovers a minefield
          entry(2163, "mine-found"));   // X discovers a minefield in hex H using an active probe

    /** Rolls that are an event only on one outcome, recognised by the branch the engine rendered. */
    private static final int SHUTDOWN_ROLL = 5060;
    private static final int RESTART_ROLL = 5050;
    private static final int CONSCIOUSNESS_ROLL = 6030;
    private static final int WAKE_ROLL = 6029;

    private static final Pattern ENTITY_ID = Pattern.compile("data-entity-id='(\\d+)'");

    private EventExtractor() {}

    static List<EventView> extract(int round, List<AttackExtractor.Line> lines) {
        List<EventView> events = new ArrayList<>();
        int lastUnit = -1;
        for (AttackExtractor.Line line : lines) {
            String text = String.join(" ", ViewModelBuilder.plainTextLines(line.html()));
            Integer named = firstEntityId(line.html());
            int unit = (named != null) ? named : (line.subject() >= 0) ? line.subject() : lastUnit;
            String kind = kindOf(line.messageId(), text);
            if ((kind != null) && !text.isEmpty()) {
                events.add(new EventView(round, events.size(), kind, (unit >= 0) ? unit : null, text));
            }
            if (named != null) {
                lastUnit = named;
            } else if (line.subject() >= 0) {
                lastUnit = line.subject();
            }
        }
        return events;
    }

    static @Nullable String kindOf(int messageId, String text) {
        String kind = KINDS.get(messageId);
        if (kind != null) {
            return kind;
        }
        String lower = text.toLowerCase(java.util.Locale.ROOT);
        return switch (messageId) {
            case SHUTDOWN_ROLL -> lower.contains("shuts down") ? "shutdown" : null;
            case RESTART_ROLL -> lower.contains("successful") ? "startup" : null;
            case CONSCIOUSNESS_ROLL -> lower.contains("blacks out") ? "unconscious" : null;
            case WAKE_ROLL -> lower.contains("successful") ? "conscious" : null;
            default -> null;
        };
    }

    private static @Nullable Integer firstEntityId(String html) {
        Matcher m = ENTITY_ID.matcher(html);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }
}
