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
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import megamek.common.enums.GamePhase;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.game.Game;
import megamek.logging.MMLogger;

/**
 * A Solaris VII campaign bout in progress: watches the server's game and, the first time it enters the victory
 * phase, builds the result document there (on the thread changing the game, so the read is consistent) and hands it
 * to the {@link S7ResultReporter}: {@code s7.bout-result/3} for a duel, {@code s7.bout-result/4} for a multi-unit
 * ({@code s7.scenario-input/3}) bout, for which it also notes, at the end of each round, the round each combatant went
 * out of the fight in. The engine's victory phase is the only trigger: the gateway never decides that a bout is over.
 */
public final class S7Bout {
    private static final MMLogger LOGGER = MMLogger.create(S7Bout.class);

    private final S7ScenarioInput bout;
    private final S7ResultReporter reporter;
    private final AtomicBoolean ended = new AtomicBoolean();
    private final CompletableFuture<S7BoutResult.Document> result = new CompletableFuture<>();
    private final CompletableFuture<S7BoutResult.DocumentV2> resultV2 = new CompletableFuture<>();
    /** Unit id to the round it went out of the fight in (multi-unit bouts). */
    private final Map<Integer, Integer> outRounds = new ConcurrentHashMap<>();
    private final CompletableFuture<S7ResultReporter.Delivery> delivery = new CompletableFuture<>();

    public S7Bout(S7ScenarioInput bout, S7ResultReporter reporter) {
        this.bout = bout;
        this.reporter = reporter;
    }

    /** Watches this game (the one the server plays, as loaded by {@link ScenarioSeeder#load}). */
    public S7Bout attach(Game game) {
        game.addGameListener(new GameListenerAdapter() {
            @Override
            public void gamePhaseChange(GamePhaseChangeEvent event) {
                if (event.getNewPhase() == GamePhase.VICTORY) {
                    report(game);
                } else if (bout.isMultiUnit() && event.getNewPhase().isReport()) {
                    noteOut(game);
                }
            }
        });
        return this;
    }

    /** A report phase of a multi-unit bout: the round each newly fallen combatant went out in. */
    void noteOut(Game game) {
        int round = Math.max(0, game.getCurrentRound());
        for (S7ScenarioInput.Seat seat : bout.seats()) {
            try {
                if (!outRounds.containsKey(seat.externalId()) && S7BoutResult.isOut(game, seat.externalId())) {
                    outRounds.put(seat.externalId(), round);
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Bout {}: could not read unit {}: {}", bout.boutId(), seat.externalId(), e.getMessage());
            }
        }
    }

    /** Only the first victory phase counts (the server resets the game to its lobby afterwards). */
    void report(Game game) {
        if (!ended.compareAndSet(false, true)) {
            return;
        }
        String json;
        try {
            if (bout.isMultiUnit()) {
                S7BoutResult.DocumentV2 document = S7BoutResult.buildV2(game, bout, Instant.now(), outRounds);
                LOGGER.info("Bout {} ({}) over after {} rounds: winner {} ({})", bout.boutId(), bout.format(),
                      document.rounds(), document.outcome().winner(), document.outcome().reason());
                resultV2.complete(document);
                json = S7BoutResult.toJson(document);
            } else {
                S7BoutResult.Document document = S7BoutResult.build(game, bout, Instant.now());
                LOGGER.info("Bout {} over after {} rounds: winner {} ({})", bout.boutId(), document.rounds(),
                      document.outcome().winner(), document.outcome().reason());
                result.complete(document);
                json = S7BoutResult.toJson(document);
            }
        } catch (RuntimeException e) {
            // Never into the game thread: the bout is over either way, and the GM can still record it by hand.
            LOGGER.error(e, "Could not build the result of bout {}", bout.boutId());
            result.completeExceptionally(e);
            resultV2.completeExceptionally(e);
            delivery.completeExceptionally(e);
            return;
        }
        reporter.submit(json).whenComplete((outcome, failure) -> {
            if (failure != null) {
                delivery.completeExceptionally(failure);
            } else {
                delivery.complete(outcome);
            }
        });
    }

    /** The duel's result document, once the game has ended. */
    public CompletableFuture<S7BoutResult.Document> result() {
        return result;
    }

    /** A multi-unit bout's result document, once the game has ended. */
    public CompletableFuture<S7BoutResult.DocumentV2> resultV2() {
        return resultV2;
    }

    /** How the result's delivery ended. */
    public CompletableFuture<S7ResultReporter.Delivery> delivery() {
        return delivery;
    }
}
