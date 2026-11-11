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
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import megamek.gateway.AttackExtractor.Line;
import megamek.gateway.ViewModel.AttackView;
import megamek.gateway.ViewModel.HitView;
import org.junit.jupiter.api.Test;

/**
 * The attack extractor against report sequences shaped like the engine's (HTML as {@code Report.text()} renders it:
 * unit names wrapped in {@code data-entity-id} spans, outcomes in {@code success} / {@code miss} spans).
 */
class AttackExtractorTest {

    private static String unit(int id, String name, String owner) {
        return "<span class='entity-name' data-entity-id='" + id + "'><a href='entity:" + id + "'>" + name
              + "</a></span> (<B><font color='#ff0000'>" + owner + "</font></B>)";
    }

    private static Line line(int id, int subject, String html) {
        return new Line(id, subject, html);
    }

    @Test
    void weaponHitWithDamageTransfer() {
        List<AttackView> attacks = AttackExtractor.extract(9, List.of(
              line(3100, 101, "<B>Weapons fire for " + unit(101, "Rifleman RFL-3N", "Red") + "</B><br>"),
              line(3115, 101, "Large Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs <a href='tooltip:Gunnery 4 + range 2'>7</a>,"),
              line(3155, 101, "rolls <a href='tooltip:3 + 4'>7</a> :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LL."),
              line(6130, 201, "8 damage transfers to LT."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LT.")));
        assertEquals(List.of(new AttackView(9, 0, "weapon", 101, 201, "Marauder MAD-3R", "Large Laser", 7, 7, true,
              8, List.of("LL", "LT"))), attacks);
    }

    @Test
    void damageFromAFallAfterTheAttackIsNotTheWeapons() {
        List<AttackView> attacks = AttackExtractor.extract(9, List.of(
              line(3100, 201, "<B>Weapons fire for " + unit(201, "Marauder MAD-3R", "Blue") + "</B>"),
              line(3115, 201, "Medium Laser at <B>" + unit(101, "Rifleman RFL-3N", "Red") + "</B>;"),
              line(3150, 201, " needs 7,"),
              line(3155, 201, "rolls 10 :"),
              line(3390, 201, "<span class='success'><B>hits</B></span>."),
              line(6065, 101, unit(101, "Rifleman RFL-3N", "Red") + " takes 5 damage to CT."),
              line(3900, -1, "<br><B>Piloting Rolls</B>"),
              line(2280, 101, unit(101, "Rifleman RFL-3N", "Red") + " must make 1 piloting skill roll(s) (20+ damage)."),
              line(2310, 101, unit(101, "Rifleman RFL-3N", "Red") + " falls on its rear, suffering 6 damage."),
              line(6065, 101, unit(101, "Rifleman RFL-3N", "Red") + " takes 5 damage to RA."),
              line(6065, 101, unit(101, "Rifleman RFL-3N", "Red") + " takes 1 damage to RTR.")));
        assertEquals(1, attacks.size());
        assertEquals(5, attacks.getFirst().damage());
        assertEquals(List.of("CT"), attacks.getFirst().locations());
    }

    @Test
    void missesImpossibleShotsAndHexTargets() {
        List<AttackView> attacks = AttackExtractor.extract(2, List.of(
              line(3100, 201, "<B>Weapons fire for " + unit(201, "Marauder MAD-3R", "Blue") + "</B>"),
              line(3115, 201, "PPC at <B>" + unit(101, "Rifleman RFL-3N", "Red") + "</B>;"),
              line(3150, 201, " needs <a href='tooltip:x'>10</a>,"),
              line(3155, 201, "rolls <a href='tooltip:x'>6</a> :"),
              line(3220, 201, "<span class='miss'><B>misses</B></span>"),
              line(3115, 201, "AC/5 at <B>" + unit(101, "Rifleman RFL-3N", "Red") + "</B>;"),
              line(3135, 201, ", but the shot is impossible (target is out of range)"),
              line(3120, 201, "Medium Laser at <B>Hex 0507</B>"),
              line(3145, 201, ", the shot is an automatic hit (hex target),")));
        assertEquals(3, attacks.size(), attacks.toString());
        assertEquals(Boolean.FALSE, attacks.get(0).hit());
        assertEquals(10, attacks.get(0).toHit());
        assertEquals(6, attacks.get(0).roll());
        assertEquals(Boolean.FALSE, attacks.get(1).hit());
        assertNull(attacks.get(1).roll());
        assertNull(attacks.get(2).targetId());
        assertEquals("Hex 0507", attacks.get(2).target());
        assertEquals(Boolean.TRUE, attacks.get(2).hit());
        assertEquals(List.of(0, 1, 2), attacks.stream().map(AttackView::index).toList());
    }

    @Test
    void physicalAttacks() {
        List<AttackView> attacks = AttackExtractor.extract(4, List.of(
              line(4005, 101, "<B>Physical attacks for " + unit(101, "Rifleman RFL-3N", "Red") + "</B>"),
              line(4055, 101, "Kick (left leg) at " + unit(201, "Marauder MAD-3R", "Blue")),
              line(4025, 101, "; needs 6, rolls 8 :"),
              line(4040, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 12 damage to RL.")));
        assertEquals(List.of(new AttackView(4, 0, "physical", 101, 201, "Marauder MAD-3R", "Kick (left leg)", 6, 8,
              true, 12, List.of("RL"))), attacks);
    }

    @Test
    void aPlayersCopyHasNoSubjectsSoIdsComeFromTheMarkup() {
        // Report.subject is transient: the copies a client receives carry none (the builder passes -1).
        List<AttackView> attacks = AttackExtractor.extract(9, List.of(
              line(3100, -1, "<B>Weapons fire for " + unit(101, "Rifleman RFL-3N", "Red") + "</B>"),
              line(3115, -1, "Large Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, -1, " needs 7,"),
              line(3155, -1, "rolls 9 :"),
              line(3390, -1, "<span class='success'><B>hits</B></span>."),
              line(6065, -1, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LT."),
              line(3100, -1, "<B>Weapons fire for ******** (********)</B>"),
              line(3115, -1, "******** at <B>" + unit(101, "Rifleman RFL-3N", "Red") + "</B>;")));
        assertEquals(1, attacks.size(), "the hidden attacker's shot cannot be placed: " + attacks);
        assertEquals(101, attacks.getFirst().attackerId());
        assertEquals(201, attacks.getFirst().targetId());
        assertEquals(8, attacks.getFirst().damage());
    }

    @Test
    void obscuredReportsLeaveValuesUnknown() {
        // A double-blind player's copy: the attacker's name and the to-hit data are hidden.
        List<AttackView> attacks = AttackExtractor.extract(5, List.of(
              line(3100, 201, "<B>Weapons fire for ******** (********)</B>"),
              line(3115, 201, "******** at <B>" + unit(101, "Rifleman RFL-3N", "Red") + "</B>;"),
              line(3150, 201, " needs ********,"),
              line(3155, 201, "rolls ******** :")));
        assertEquals(1, attacks.size());
        assertNull(attacks.getFirst().toHit());
        assertNull(attacks.getFirst().roll());
        assertNull(attacks.getFirst().hit());
        assertEquals(101, attacks.getFirst().targetId());
    }

    /**
     * Play-UI readout (additive in 0.10): each hit carries the location, the damage and what the engine said was left
     * there — "N Armor remaining", "Armor destroyed.", "N Internal Structure remaining.", "SECTION DESTROYED." — and the
     * attack itself is unchanged.
     */
    @Test
    void hitsCarryWhatTheEngineSaidWasLeft() {
        AttackExtractor.Extracted fire = AttackExtractor.extractAll(3, List.of(
              line(3100, 101, "<B>Weapons fire for " + unit(101, "Rifleman RFL-3N", "Red") + "</B>"),
              line(3115, 101, "Large Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 7,"),
              line(3155, 101, "rolls 9 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LA."),
              line(6085, 201, " 4 Armor remaining."),
              line(3115, 101, "Medium Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 6,"),
              line(3155, 101, "rolls 8 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 5 damage to LA."),
              line(6090, 201, " Armor destroyed."),
              line(6100, 201, " <span class='info'>6 Internal Structure remaining.</span>"),
              line(3115, 101, "AC/20 at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 8,"),
              line(3155, 101, "rolls 11 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6070, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 20 damage to Internal Structure of LA."),
              line(6115, 201, " <span class='warning'>SECTION DESTROYED.</span>")));
        assertEquals(3, fire.attacks().size());
        assertEquals(List.of("LA"), fire.attacks().getFirst().locations());
        assertEquals(8, fire.attacks().getFirst().damage());
        assertEquals(List.of(
              new HitView(3, 0, 201, "LA", 8, false, 4, null, false, false),
              new HitView(3, 1, 201, "LA", 5, false, 0, 6, true, false),
              new HitView(3, 2, 201, "LA", 20, true, null, 0, false, true)), fire.hits());
        // The old entry point returns exactly the attacks it always did.
        assertEquals(fire.attacks(), AttackExtractor.extract(3, List.of(
              line(3100, 101, "<B>Weapons fire for " + unit(101, "Rifleman RFL-3N", "Red") + "</B>"),
              line(3115, 101, "Large Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 7,"),
              line(3155, 101, "rolls 9 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LA."),
              line(6085, 201, " 4 Armor remaining."),
              line(3115, 101, "Medium Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 6,"),
              line(3155, 101, "rolls 8 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 5 damage to LA."),
              line(6090, 201, " Armor destroyed."),
              line(6100, 201, " <span class='info'>6 Internal Structure remaining.</span>"),
              line(3115, 101, "AC/20 at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 8,"),
              line(3155, 101, "rolls 11 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6070, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 20 damage to Internal Structure of LA."),
              line(6115, 201, " <span class='warning'>SECTION DESTROYED.</span>"))));
    }

    /** A transfer moves the reported damage on: the destroyed location's hit keeps only what it absorbed. */
    @Test
    void aTransferMovesTheHitsDamageOn() {
        AttackExtractor.Extracted fire = AttackExtractor.extractAll(9, List.of(
              line(3100, 101, "<B>Weapons fire for " + unit(101, "Rifleman RFL-3N", "Red") + "</B><br>"),
              line(3115, 101, "Large Laser at <B>" + unit(201, "Marauder MAD-3R", "Blue") + "</B>;"),
              line(3150, 101, " needs 7,"),
              line(3155, 101, "rolls 7 :"),
              line(3390, 101, "<span class='success'><B>hits</B></span>."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LL."),
              line(6130, 201, "8 damage transfers to LT."),
              line(6065, 201, unit(201, "Marauder MAD-3R", "Blue") + " takes 8 damage to LT."),
              line(6085, 201, " 2 Armor remaining.")));
        assertEquals(List.of(new HitView(9, 0, 201, "LL", 0, false, null, null, false, false),
              new HitView(9, 0, 201, "LT", 8, false, 2, null, false, false)), fire.hits());
    }
}
