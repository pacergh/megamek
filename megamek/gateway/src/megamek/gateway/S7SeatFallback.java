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

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import megamek.common.Player;
import megamek.common.enums.GamePhase;
import megamek.logging.MMLogger;
import megamek.server.Server;

/**
 * Princess flies every human seat of a bout that nobody flies: a seat not claimed by its join deadline, and, after the
 * deadline, a seat whose browser gave it back or went away for longer than the seat grace. So a bout can never stall
 * waiting for a human. Before the deadline a released seat simply opens again (its join link still works).
 */
final class S7SeatFallback implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(S7SeatFallback.class);

    /** Connects Princess for one faction (the seeder's bots, in the gateway). */
    @FunctionalInterface
    interface PrincessConnector {
        void connect(String faction) throws Exception;
    }

    private final S7Seats.Grants grants;
    private final SeatManager seats;
    private final Server server;
    private final PrincessConnector princess;
    private final List<String> takenOver = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway seat fallback");
        thread.setDaemon(true);
        return thread;
    });
    private volatile boolean deadlinePassed;
    private volatile boolean closed;

    S7SeatFallback(S7Seats.Grants grants, SeatManager seats, Server server, PrincessConnector princess) {
        this.grants = grants;
        this.seats = seats;
        this.server = server;
        this.princess = princess;
    }

    /** Arms the deadline and starts watching released seats. */
    S7SeatFallback start(Instant now) {
        seats.setReleaseListener(this::released);
        long delay = Math.max(0, Duration.between(now, grants.deadline()).toMillis());
        timer.schedule(this::deadline, delay, TimeUnit.MILLISECONDS);
        LOGGER.info("Human seats {}: Princess takes any not claimed within {} s",
              grants.seats().stream().map(S7Seats.Grant::faction).toList(), delay / 1000);
        return this;
    }

    private void deadline() {
        deadlinePassed = true;
        for (S7Seats.Grant grant : grants.seats()) {
            takeOver(grant, "not claimed by the join deadline");
        }
    }

    private void released(Seat seat) {
        if (!deadlinePassed || closed) {
            return;
        }
        S7Seats.Grant grant = grants.forPlayer(seat.playerId());
        if (grant != null) {
            timer.execute(() -> takeOver(grant, "its player left after the join deadline"));
        }
    }

    private void takeOver(S7Seats.Grant grant, String why) {
        if (closed || seats.isPrincessFlown(grant.playerId()) || !gameRunning()) {
            return;
        }
        if (!seats.reserveForPrincess(grant.playerId())) {
            return;
        }
        boolean[] ghost = new boolean[1];
        server.runUnderServerLock(() -> {
            Player player = server.getGame().getPlayer(grant.playerId());
            ghost[0] = (player != null) && player.isGhost();
        });
        if (!ghost[0]) {
            // Somebody plays it outside the gateway (a Java client by name): leave it to them.
            LOGGER.info("Seat {} is played by a connected client; Princess stays out", grant.faction());
            return;
        }
        try {
            princess.connect(grant.faction());
            takenOver.add(grant.faction());
            LOGGER.info("Princess flies seat {} ({})", grant.faction(), why);
            server.sendServerChat("Princess takes " + grant.faction() + " (" + why + ").");
        } catch (Exception e) {
            LOGGER.error(e, "Princess could not take seat {}", grant.faction());
        }
    }

    private boolean gameRunning() {
        GamePhase phase = server.getGame().getPhase();
        return !phase.isVictory() && !phase.isLounge();
    }

    /** The factions Princess took over, in order. */
    List<String> takenOver() {
        return new ArrayList<>(takenOver);
    }

    boolean deadlinePassed() {
        return deadlinePassed;
    }

    @Override
    public void close() {
        closed = true;
        timer.shutdownNow();
    }
}
