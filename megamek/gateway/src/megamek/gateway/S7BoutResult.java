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
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.game.Game;
import megamek.common.interfaces.IEntityRemovalConditions;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import megamek.gateway.ViewModel.UnitView;

/**
 * The bout's result as the campaign manager's {@code s7.bout-result/1} document, built from the server's game when it
 * enters the victory phase: the engine's verdict (who won, and why the game ended) and each side's unit as the
 * spectator view model shows it (armor and internal structure remaining and maximum, destroyed, pilot hits, dead),
 * plus whether the pilot ejected.
 *
 * <p>Field names and enums are the contract's. {@code salvage} is left out: the GM proposes it in the manager.</p>
 */
public final class S7BoutResult {

    public static final String CONTRACT = "s7.bout-result/1";

    /** At most this many log lines travel with the result (the contract allows 500). */
    static final int MAX_LOG_LINES = 200;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Document(String contract, String boutId, String gameId, String endedAt, int rounds,
          Outcome outcome, List<UnitResult> units, List<String> log) {}

    /** {@code winner}: a, b or draw. {@code reason}: destroyed, ejected, surrender, forfeit, timeout or other. */
    public record Outcome(String winner, String reason) {}

    /** {@code state}: intact, damaged or destroyed. */
    public record UnitResult(String side, int externalId, String state, int armorRemaining, int armorMax,
          int internalRemaining, int internalMax, PilotResult pilot) {}

    /** {@code hits} as the engine counts them, 0-6 (6 = dead). */
    public record PilotResult(int hits, boolean dead, boolean ejected) {}

    private S7BoutResult() {}

    /** One side's unit at the end: the engine's entity and its view-model row. */
    private record Final(String side, Entity entity, UnitView view, int ownerId, int team) {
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
                  view.internalRemaining(), view.internalMax(), new PilotResult(dead ? 6 : hits, dead, ejected()));
        }
    }

    /**
     * Must run while the game cannot change (on the thread entering the victory phase, or under the server lock).
     *
     * @throws IllegalStateException when a side's unit is not in the game at all
     */
    public static Document build(Game game, S7ScenarioInput bout, Instant endedAt) {
        Final a = finalState(game, bout.side("a"));
        Final b = finalState(game, bout.side("b"));
        String winner = winner(game, a, b);
        return new Document(CONTRACT,
              bout.boutId(),
              game.getUUIDString(),
              DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(endedAt.truncatedTo(ChronoUnit.SECONDS)
                    .atOffset(ZoneOffset.UTC)),
              Math.max(0, game.getCurrentRound()),
              new Outcome(winner, reason(game, winner, a, b)),
              List.of(a.toResult(bout.side("a").unit().externalId()), b.toResult(bout.side("b").unit().externalId())),
              log(game));
    }

    public static String toJson(Document document) {
        return Frames.toJson(document);
    }

    private static Final finalState(Game game, S7ScenarioInput.Side side) {
        int id = side.unit().externalId();
        Entity entity = game.getEntityFromAllSources(id);
        if (entity == null) {
            throw new IllegalStateException("Side " + side.side() + "'s unit " + id + " is not in the game");
        }
        boolean removed = game.getEntity(id) == null;
        Player owner = game.getPlayer(entity.getOwnerId());
        return new Final(side.side(), entity, ViewModelBuilder.unit(entity, removed), entity.getOwnerId(),
              (owner == null) ? Player.TEAM_NONE : owner.getTeam());
    }

    /** The engine's winner (a player, or a team) mapped to the side that owns it; anything else is a draw. */
    static String winner(Game game, Final a, Final b) {
        int player = game.getVictoryPlayerId();
        int team = game.getVictoryTeam();
        boolean aWins = (player != Player.PLAYER_NONE) ? (player == a.ownerId())
              : ((team != Player.TEAM_NONE) && (team == a.team()));
        boolean bWins = (player != Player.PLAYER_NONE) ? (player == b.ownerId())
              : ((team != Player.TEAM_NONE) && (team == b.team()));
        if (aWins == bWins) {
            return "draw";
        }
        return aWins ? "a" : "b";
    }

    /** Why the game ended, from the loser's unit (both units, for a draw). */
    static String reason(Game game, String winner, Final a, Final b) {
        if (winner.equals("draw")) {
            if (game.gameTimerIsExpired()) {
                return "timeout";
            }
            if ((a.out() || a.pilotDead()) && (b.out() || b.pilotDead())) {
                return (a.ejected() && b.ejected()) ? "ejected" : "destroyed";
            }
            return "other";
        }
        Final loser = winner.equals("a") ? b : a;
        if (loser.ejected()) {
            return "ejected";
        }
        if (loser.out() || loser.pilotDead()) {
            return "destroyed";
        }
        if (loser.isRemovedAs(IEntityRemovalConditions.REMOVE_IN_RETREAT, IEntityRemovalConditions.REMOVE_PUSHED,
              IEntityRemovalConditions.REMOVE_CAPTURED)) {
            // fled the arena, was pushed out of it, or captured: the fight was conceded
            return "surrender";
        }
        if (loser.isRemovedAs(IEntityRemovalConditions.REMOVE_NEVER_JOINED)) {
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
