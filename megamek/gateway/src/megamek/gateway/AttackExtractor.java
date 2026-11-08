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

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import megamek.gateway.ViewModel.AttackView;

/**
 * Reads the attacks of one round out of the engine's own reports, so the board can draw fire lines and hit flashes.
 * Nothing is computed here: every value is what the engine wrote into its reports. The reports are recognised by their
 * message id (see {@code report-messages.properties}) and the unit ids the engine embeds in them
 * ({@code data-entity-id='N'}, from {@code Report.addDesc}); hit or miss is the engine's own {@code success} /
 * {@code miss} markup.
 *
 * <p>A report sequence for one attacker looks like: 3100 "Weapons fire for X" (subject = attacker), then per weapon
 * 3115 "W at T (owner);", 3150 "needs N,", 3155 "rolls R :", an outcome ({@code class='miss'} or
 * {@code class='success'}), and damage reports 6065 / 6070 / 6175 whose subject is the damaged unit (6130 "N damage
 * transfers to L" moves damage on to the next location). Physical attacks
 * use 4005 (announce), 4010 / 4055 / ... (attack) and 4025 "needs N, rolls R".</p>
 *
 * <p>In a player's view the reports are the copies the server sent that player. {@code Report.subject} is transient, so
 * those copies carry no subject (the caller passes -1): unit ids then come only from the {@code data-entity-id}
 * markup, and an attack whose attacker is obscured (double-blind) cannot be placed and is left out. Other obscured
 * values simply stay null.</p>
 */
final class AttackExtractor {

    /** "Weapons fire for", "Strafing run for", "Pointblank shots for". */
    private static final Set<Integer> WEAPON_ANNOUNCE = Set.of(3100, 3101, 3102);
    private static final int PHYSICAL_ANNOUNCE = 4005;
    /** Weapon attack lines: "W at T", "W (ammo) at T", "W at hex", artillery variants. */
    private static final Set<Integer> WEAPON_ATTACK = Set.of(3115, 3116, 3120, 3124, 3126);
    /** Physical attack lines that name a target: punch, kick, frenzy, brush off. */
    private static final Set<Integer> PHYSICAL_ATTACK = Set.of(4010, 4055, 4070, 4085);
    private static final Set<Integer> IMPOSSIBLE = Set.of(3135, 4015, 4060, 4075, 4090);
    private static final Set<Integer> AUTOMATIC_HIT = Set.of(3145, 4020, 4065, 4080);
    private static final int AUTOMATIC_MISS = 3140;
    private static final int NEEDS = 3150;
    private static final int ROLLS = 3155;
    private static final int PHYSICAL_NEEDS_ROLLS = 4025;
    /** "T takes N damage to L", "... to Internal Structure of L", "T is hit for N damage!" (subject = damaged unit). */
    private static final Set<Integer> DAMAGE = Set.of(6065, 6070, 6175);
    /**
     * "N damage transfers to L": the engine reports the full amount against the destroyed location and then again
     * against the next one, so a transfer is subtracted to count each point once.
     */
    private static final int DAMAGE_TRANSFER = 6130;
    /**
     * Reports that end the current attack: what follows is not its damage. The "Piloting Rolls" section, piloting
     * roll announcements and falls (whose damage reports look like weapon damage), and phase headers.
     */
    private static final Set<Integer> ENDS_ATTACK = Set.of(3900, 2275, 2280, 2310, 2315, 6280, 4000);

    private static final Pattern ENTITY_ID = Pattern.compile("data-entity-id='(\\d+)'");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+");
    private static final Pattern TAKES_DAMAGE = Pattern.compile("takes (\\d+) damage to (?:Internal Structure of )?(.+?)\\.?$");
    private static final Pattern HIT_FOR = Pattern.compile("is hit for (\\d+) damage");

    private AttackExtractor() {}

    /** One report of a round: its message id, subject (-1 when unknown) and rendered HTML ({@code Report.text()}). */
    record Line(int messageId, int subject, String html) {}

    static List<AttackView> extract(int round, List<Line> lines) {
        List<AttackView> attacks = new ArrayList<>();
        int attacker = -1;
        String kind = "weapon";
        Builder current = null;
        for (Line line : lines) {
            int id = line.messageId();
            if (ENDS_ATTACK.contains(id)) {
                current = finish(current, attacks);
            } else if (WEAPON_ANNOUNCE.contains(id) || (id == PHYSICAL_ANNOUNCE)) {
                current = finish(current, attacks);
                // "Weapons fire for <unit>": the unit's id is in its name's markup (and in the subject, server-side).
                Integer named = firstEntityId(line.html());
                attacker = (named != null) ? named : line.subject();
                kind = (id == PHYSICAL_ANNOUNCE) ? "physical" : "weapon";
            } else if (WEAPON_ATTACK.contains(id) || PHYSICAL_ATTACK.contains(id)) {
                current = finish(current, attacks);
                int by = (attacker >= 0) ? attacker : line.subject();
                if (by < 0) {
                    // The attacker is hidden from this viewer: nothing to draw a line from.
                    continue;
                }
                current = new Builder(round, attacks.size(), PHYSICAL_ATTACK.contains(id) ? "physical" : kind, by);
                String text = plain(line.html());
                int at = text.indexOf(" at ");
                current.weapon = (at > 0) ? text.substring(0, at).strip() : text;
                if (at > 0) {
                    String target = text.substring(at + 4).strip();
                    int paren = target.lastIndexOf(" (");
                    current.target = stripTrailing((paren > 0) ? target.substring(0, paren) : target);
                }
                Matcher m = ENTITY_ID.matcher(line.html());
                if (m.find()) {
                    current.targetId = Integer.parseInt(m.group(1));
                }
            } else if (current != null) {
                apply(current, line);
            }
        }
        finish(current, attacks);
        return attacks;
    }

    private static void apply(Builder attack, Line line) {
        int id = line.messageId();
        String html = line.html();
        if (IMPOSSIBLE.contains(id) || (id == AUTOMATIC_MISS)) {
            attack.hit = false;
        } else if (AUTOMATIC_HIT.contains(id)) {
            attack.hit = true;
        } else if (id == NEEDS) {
            attack.toHit = firstNumber(plain(html));
        } else if (id == ROLLS) {
            attack.roll = firstNumber(plain(html));
        } else if (id == PHYSICAL_NEEDS_ROLLS) {
            Matcher m = NUMBER.matcher(plain(html));
            if (m.find()) {
                attack.toHit = Integer.parseInt(m.group());
                if (m.find()) {
                    attack.roll = Integer.parseInt(m.group());
                }
            }
        } else if (id == DAMAGE_TRANSFER) {
            Integer transferred = firstNumber(plain(html));
            if (transferred != null) {
                attack.damage -= transferred;
            }
        } else if (DAMAGE.contains(id)) {
            String text = plain(html);
            Matcher takes = TAKES_DAMAGE.matcher(text);
            Matcher hitFor = HIT_FOR.matcher(text);
            if (takes.find()) {
                attack.damage += Integer.parseInt(takes.group(1));
                attack.locations.add(takes.group(2).strip());
            } else if (hitFor.find()) {
                attack.damage += Integer.parseInt(hitFor.group(1));
            }
            if (attack.targetId == null) {
                Integer named = firstEntityId(html);
                if (named != null) {
                    attack.targetId = named;
                } else if (line.subject() >= 0) {
                    attack.targetId = line.subject();
                }
            }
            if (attack.hit == null) {
                attack.hit = true;
            }
        }
        // The first hit/miss markup after the roll is the outcome; later lines (AMS, crits) don't change it.
        if ((attack.hit == null) && (attack.roll != null || attack.toHit != null || id == AUTOMATIC_MISS)) {
            if (html.contains("class='miss'")) {
                attack.hit = false;
            } else if (html.contains("class='success'")) {
                attack.hit = true;
            }
        }
    }

    private static Builder finish(Builder attack, List<AttackView> into) {
        if (attack != null) {
            into.add(attack.build());
        }
        return null;
    }

    private static Integer firstEntityId(String html) {
        Matcher m = ENTITY_ID.matcher(html);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    private static Integer firstNumber(String text) {
        Matcher m = NUMBER.matcher(text);
        return m.find() ? Integer.parseInt(m.group()) : null;
    }

    private static String stripTrailing(String s) {
        String t = s.strip();
        while (!t.isEmpty() && (t.endsWith(";") || t.endsWith(",") || t.endsWith(":"))) {
            t = t.substring(0, t.length() - 1).strip();
        }
        return t;
    }

    private static String plain(String html) {
        return String.join(" ", ViewModelBuilder.plainTextLines(html));
    }

    private static final class Builder {
        final int round;
        final int index;
        final String kind;
        final int attackerId;
        Integer targetId;
        String target;
        String weapon;
        Integer toHit;
        Integer roll;
        Boolean hit;
        int damage;
        final List<String> locations = new ArrayList<>();

        Builder(int round, int index, String kind, int attackerId) {
            this.round = round;
            this.index = index;
            this.kind = kind;
            this.attackerId = attackerId;
        }

        AttackView build() {
            return new AttackView(round, index, kind, attackerId, targetId, target, weapon, toHit, roll, hit, damage,
                  List.copyOf(locations));
        }
    }
}
