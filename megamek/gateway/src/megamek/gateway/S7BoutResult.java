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

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.annotation.Nullable;
import megamek.common.CriticalSlot;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.equipment.Mounted;
import megamek.common.equipment.WeaponType;
import megamek.common.game.Game;
import megamek.common.interfaces.IEntityRemovalConditions;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import megamek.gateway.ViewModel.UnitView;

/**
 * The bout's result as the campaign manager's {@code s7.bout-result} document, built from the server's game when it
 * enters the victory phase: the engine's verdict (who won, and why the game ended) and each combatant's unit as the
 * spectator view model shows it (armor and internal structure remaining and maximum, destroyed, pilot hits, dead),
 * plus whether the pilot ejected.
 *
 * <p>Two versions, chosen by the scenario-input it answers. A duel ({@code s7.scenario-input/1} or {@code /2}) gets
 * {@code s7.bout-result/1} ({@link #CONTRACT}): exactly two units, sides a and b, unchanged. A multi-unit bout
 * ({@code s7.scenario-input/3}) gets {@code s7.bout-result/2} ({@link #CONTRACT_V2}): every combatant, each with its
 * side, plus the round it went out ({@code outRound}, null if it was still in at the end), how many of the bout's
 * units the engine credits it with killing ({@code kills}) and which unit killed it ({@code killedBy}). The winner is
 * a side id (a to l) or a draw.</p>
 *
 * <p>Field names and enums are the contract's. {@code salvage} is left out: the GM proposes it in the manager.</p>
 *
 * <p>Economy phase 1 (the campaign manager's Run L4): both now carry each 'Mek's damage by location, so the manager
 * can track what is damaged until it is repaired, and so they are reported as the additive versions
 * {@code s7.bout-result/3} (a duel: /1 plus {@code damage}) and {@code s7.bout-result/4} (a multi-unit bout: /2 plus
 * {@code damage}). Every /1 and /2 field is unchanged; a unit that isn't a 'Mek carries no {@code damage}.</p>
 */
public final class S7BoutResult {

    /** The duel's result before per-location damage (still accepted by the manager). */
    public static final String CONTRACT_V1 = "s7.bout-result/1";

    /** The multi-unit result before per-location damage, for an {@code s7.scenario-input/3} bout. */
    public static final String CONTRACT_V2_PLAIN = "s7.bout-result/2";

    /** A duel's result: /1 plus each unit's damage by location. */
    public static final String CONTRACT = "s7.bout-result/3";

    /** A multi-unit bout's result: /2 plus each unit's damage by location. */
    public static final String CONTRACT_V2 = "s7.bout-result/4";

    /** At most this many log lines travel with the result (the contract allows 500). */
    static final int MAX_LOG_LINES = 200;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Document(String contract, String boutId, String gameId, String endedAt, int rounds,
          Outcome outcome, List<UnitResult> units, List<String> log) {}

    /** {@code winner}: a, b or draw. {@code reason}: destroyed, ejected, surrender, forfeit, timeout or other. */
    public record Outcome(String winner, String reason) {}

    /** {@code state}: intact, damaged or destroyed. {@code damage}: the 'Mek's locations (null for other units). */
    public record UnitResult(String side, int externalId, String state, int armorRemaining, int armorMax,
          int internalRemaining, int internalMax, PilotResult pilot,
          @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable UnitDamage damage) {}

    /**
     * One location at the end: armor (front, and rear where it has any) and internal structure left against the
     * unit's full values, whether it is destroyed or blown off, and its critical slots hit (1-based).
     */
    public record LocationDamage(String loc, int armor, int armorMax,
          @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer rear,
          @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Integer rearMax, int internal, int internalMax,
          boolean destroyed, boolean blownOff, List<Crit> crits) {}

    /** A critical slot hit: its 1-based slot, what it holds, and whether that is a system (engine, gyro, ...). */
    public record Crit(int slot, String name, boolean system) {}

    /** A weapon destroyed, and the location it was mounted in. */
    public record Equipment(String name, String loc) {}

    /** A 'Mek's damage: every location, and the weapons destroyed. */
    public record UnitDamage(List<LocationDamage> locations, List<Equipment> destroyedEquipment) {}

    /** {@code hits} as the engine counts them, 0-6 (6 = dead). */
    public record PilotResult(int hits, boolean dead, boolean ejected) {}

    /** {@code s7.bout-result/2}: every combatant's unit. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DocumentV2(String contract, String boutId, String gameId, String endedAt, int rounds,
          Outcome outcome, List<UnitResultV2> units, List<String> log) {}

    /** One combatant at the end; {@code outRound} and {@code killedBy} are written as null when there is none. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record UnitResultV2(String side, int externalId, String state, int armorRemaining, int armorMax,
          int internalRemaining, int internalMax, PilotResult pilot, @Nullable Integer outRound, int kills,
          @Nullable Integer killedBy, @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable UnitDamage damage) {}

    private S7BoutResult() {}

    /** One combatant's unit at the end: the engine's entity and its view-model row. */
    private record Final(String side, Entity entity, UnitView view, int ownerId, int team) {
        /** Out of the fight: the engine took the unit out, or its pilot is dead. */
        boolean gone() {
            return out() || pilotDead();
        }

        boolean ejected() {
            return (entity.getCrew() != null) && entity.getCrew().isEjected();
        }

        /** The engine took the unit out of the fight (killed, crew killed, ejected, ...). */
        boolean out() {
            return view.destroyed() || view.doomed() || isRemovedAs(IEntityRemovalConditions.REMOVE_SALVAGEABLE,
                  IEntityRemovalConditions.REMOVE_DEVASTATED, IEntityRemovalConditions.REMOVE_EJECTED);
        }

        boolean pilotDead() {
            return (view.pilot() != null) && view.pilot().dead();
        }

        boolean isRemovedAs(int... conditions) {
            if (!view.removed()) {
                return false;
            }
            for (int condition : conditions) {
                if (entity.getRemovalCondition() == condition) {
                    return true;
                }
            }
            return false;
        }

        /**
         * The machine itself is lost, as opposed to a unit the engine counts as destroyed because its crew died or
         * ejected (the 'Mek is then still standing and goes to repair, not the scrapyard). A 'Mek is wrecked when its
         * center torso structure or its engine is gone, or the engine devastated it; other unit types follow the
         * engine's destroyed flag.
         */
        boolean wrecked() {
            if (entity.getRemovalCondition() == IEntityRemovalConditions.REMOVE_DEVASTATED) {
                return true;
            }
            if (entity instanceof Mek mek) {
                return out() && ((mek.getInternal(Mek.LOC_CENTER_TORSO) <= 0) || (mek.getEngineHits() >= 3));
            }
            return out();
        }

        String state() {
            if (wrecked()) {
                return "destroyed";
            }
            boolean lost = (view.armorRemaining() < view.armorMax()) || (view.internalRemaining() < view.internalMax());
            return lost ? "damaged" : "intact";
        }

        UnitResult toResult(int externalId) {
            int hits = (view.pilot() == null) ? 0 : Math.clamp(view.pilot().hits(), 0, 6);
            boolean dead = pilotDead();
            return new UnitResult(side, externalId, state(), view.armorRemaining(), view.armorMax(),
                  view.internalRemaining(), view.internalMax(), new PilotResult(dead ? 6 : hits, dead, ejected()),
                  damageOf(entity));
        }
    }

    /**
     * A 'Mek's damage by location, from the engine's entity: each location's armor and structure left (an engine
     * sentinel such as destroyed reads as 0), destroyed and blown-off locations, the critical slots hit, destroyed
     * or missing there, and the weapons destroyed. Null for a unit that isn't a 'Mek.
     */
    static @Nullable UnitDamage damageOf(Entity entity) {
        if (!(entity instanceof Mek mek)) {
            return null;
        }
        List<LocationDamage> locations = new ArrayList<>();
        for (int loc = 0; loc < mek.locations(); loc++) {
            List<Crit> crits = new ArrayList<>();
            for (int slot = 0; slot < mek.getNumberOfCriticalSlots(loc); slot++) {
                CriticalSlot cs = mek.getCritical(loc, slot);
                if ((cs == null) || !cs.isEverHittable() || !(cs.isHit() || cs.isDestroyed() || cs.isMissing())) {
                    continue;
                }
                boolean system = cs.getType() == CriticalSlot.TYPE_SYSTEM;
                String name = system ? mek.getSystemName(cs.getIndex())
                      : (cs.getMount() == null) ? "Equipment" : cs.getMount().getName();
                crits.add(new Crit(slot + 1, name, system));
            }
            boolean rear = mek.hasRearArmor(loc);
            boolean blownOff = mek.isLocationBlownOff(loc);
            locations.add(new LocationDamage(mek.getLocationAbbr(loc), Math.max(0, mek.getArmor(loc)),
                  Math.max(0, mek.getOArmor(loc)), rear ? Math.max(0, mek.getArmor(loc, true)) : null,
                  rear ? Math.max(0, mek.getOArmor(loc, true)) : null, Math.max(0, mek.getInternal(loc)),
                  Math.max(0, mek.getOInternal(loc)), mek.isLocationTrulyDestroyed(loc) || blownOff, blownOff,
                  List.copyOf(crits)));
        }
        List<Equipment> destroyed = new ArrayList<>();
        for (Mounted<?> m : mek.getEquipment()) {
            if ((m.getType() instanceof WeaponType) && (m.isDestroyed() || m.isHit() || m.isMissing())
                  && (m.getLocation() >= 0)) {
                destroyed.add(new Equipment(m.getName(), mek.getLocationAbbr(m.getLocation())));
            }
        }
        return new UnitDamage(List.copyOf(locations), List.copyOf(destroyed));
    }

    /**
     * Must run while the game cannot change (on the thread entering the victory phase, or under the server lock).
     *
     * @throws IllegalStateException when a side's unit is not in the game at all
     */
    public static Document build(Game game, S7ScenarioInput bout, Instant endedAt) {
        Final a = finalState(game, "a", bout.side("a").unit().externalId());
        Final b = finalState(game, "b", bout.side("b").unit().externalId());
        String winner = winner(game, List.of(a, b));
        return new Document(CONTRACT,
              bout.boutId(),
              game.getUUIDString(),
              timestamp(endedAt),
              Math.max(0, game.getCurrentRound()),
              new Outcome(winner, reason(game, winner, List.of(a, b))),
              List.of(a.toResult(bout.side("a").unit().externalId()), b.toResult(bout.side("b").unit().externalId())),
              log(game));
    }

    /**
     * The {@code s7.bout-result/2} document for a multi-unit bout. Same rules as {@link #build}.
     *
     * @param outRounds each unit id that went out of the fight before the end, with the round it went out in
     */
    public static DocumentV2 buildV2(Game game, S7ScenarioInput bout, Instant endedAt, Map<Integer, Integer> outRounds) {
        List<Final> finals = new ArrayList<>();
        for (S7ScenarioInput.Seat seat : bout.seats()) {
            finals.add(finalState(game, seat.sideId(), seat.externalId()));
        }
        Set<Integer> ids = new LinkedHashSet<>();
        finals.forEach(f -> ids.add(f.entity().getId()));
        int round = Math.max(0, game.getCurrentRound());
        String winner = winner(game, finals);
        List<UnitResultV2> units = new ArrayList<>();
        for (Final f : finals) {
            UnitResult base = f.toResult(f.entity().getId());
            Integer outRound = outRounds.get(f.entity().getId());
            if ((outRound == null) && f.gone()) {
                outRound = round;
            }
            int killer = f.entity().getKillerId();
            int kills = (int) finals.stream()
                  .filter(other -> other != f && other.entity().getKillerId() == f.entity().getId())
                  .count();
            units.add(new UnitResultV2(f.side(), f.entity().getId(), base.state(), base.armorRemaining(),
                  base.armorMax(), base.internalRemaining(), base.internalMax(), base.pilot(), outRound, kills,
                  ids.contains(killer) ? killer : null, base.damage()));
        }
        return new DocumentV2(CONTRACT_V2, bout.boutId(), game.getUUIDString(), timestamp(endedAt), round,
              new Outcome(winner, reason(game, winner, finals)), units, log(game));
    }

    /** Whether a bout's unit is out of the fight now (destroyed, crew killed or ejected, removed, pilot dead). */
    static boolean isOut(Game game, int externalId) {
        Entity entity = game.getEntityFromAllSources(externalId);
        if (entity == null) {
            return false;
        }
        return finalState(game, "?", externalId).gone();
    }

    private static String timestamp(Instant endedAt) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(endedAt.truncatedTo(ChronoUnit.SECONDS)
              .atOffset(ZoneOffset.UTC));
    }

    public static String toJson(Document document) {
        return Frames.toJson(document);
    }

    public static String toJson(DocumentV2 document) {
        return Frames.toJson(document);
    }

    private static Final finalState(Game game, String side, int id) {
        Entity entity = game.getEntityFromAllSources(id);
        if (entity == null) {
            throw new IllegalStateException("Side " + side + "'s unit " + id + " is not in the game");
        }
        boolean removed = game.getEntity(id) == null;
        Player owner = game.getPlayer(entity.getOwnerId());
        return new Final(side, entity, ViewModelBuilder.unit(entity, removed), entity.getOwnerId(),
              (owner == null) ? Player.TEAM_NONE : owner.getTeam());
    }

    /**
     * The engine's winner (a player, or a team) mapped to the side its units fight for; anything else (no winner,
     * or a winner owning units on two sides) is a draw.
     */
    static String winner(Game game, List<Final> finals) {
        int player = game.getVictoryPlayerId();
        int team = game.getVictoryTeam();
        Set<String> sides = new LinkedHashSet<>();
        for (Final f : finals) {
            boolean wins = (player != Player.PLAYER_NONE) ? (player == f.ownerId())
                  : ((team != Player.TEAM_NONE) && (team == f.team()));
            if (wins) {
                sides.add(f.side());
            }
        }
        return (sides.size() == 1) ? sides.iterator().next() : "draw";
    }

    /** Why the game ended, from the losers' units (every unit, for a draw). */
    static String reason(Game game, String winner, List<Final> finals) {
        if (winner.equals("draw")) {
            if (game.gameTimerIsExpired()) {
                return "timeout";
            }
            if (finals.stream().allMatch(Final::gone)) {
                return finals.stream().allMatch(Final::ejected) ? "ejected" : "destroyed";
            }
            return "other";
        }
        List<Final> losers = finals.stream().filter(f -> !f.side().equals(winner)).toList();
        if (losers.stream().allMatch(Final::ejected)) {
            return "ejected";
        }
        if (losers.stream().allMatch(Final::gone)) {
            return "destroyed";
        }
        if (losers.stream().anyMatch(f -> f.isRemovedAs(IEntityRemovalConditions.REMOVE_IN_RETREAT,
              IEntityRemovalConditions.REMOVE_PUSHED, IEntityRemovalConditions.REMOVE_CAPTURED))) {
            // fled the arena, was pushed out of it, or captured: the fight was conceded
            return "surrender";
        }
        if (losers.stream().anyMatch(f -> f.isRemovedAs(IEntityRemovalConditions.REMOVE_NEVER_JOINED))) {
            return "forfeit";
        }
        if (game.isForceVictory()) {
            // /victory acknowledged with /defeat
            return "surrender";
        }
        return "other";
    }

    /** The whole game's reports as plain text, the last {@link #MAX_LOG_LINES} lines. */
    static List<String> log(Game game) {
        List<String> lines = new ArrayList<>();
        for (int round = 1; round <= Math.max(1, game.getCurrentRound()); round++) {
            List<Report> reports = game.getReports(round);
            if (reports == null) {
                continue;
            }
            StringBuilder html = new StringBuilder();
            for (Report report : reports) {
                html.append(report.text());
            }
            lines.addAll(ViewModelBuilder.plainTextLines(html.toString()));
        }
        return (lines.size() > MAX_LOG_LINES) ? List.copyOf(lines.subList(lines.size() - MAX_LOG_LINES, lines.size()))
              : lines;
    }
}
