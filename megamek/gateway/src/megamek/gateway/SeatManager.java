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

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

import io.javalin.websocket.WsContext;
import jakarta.annotation.Nullable;
import megamek.MMConstants;
import megamek.common.Player;
import megamek.common.game.Game;
import megamek.gateway.Seat.SeatException;
import megamek.logging.MMLogger;
import megamek.server.Server;

/**
 * Hands out browser seats. A browser may take any player slot that nobody is connected to (a ghost player), exactly
 * the slots a Java client could take by connecting under that name; the server decides, the gateway only asks. An
 * optional seat key (gateway option {@code --seat-key}) must be presented to take a seat, since MegaMek itself has no
 * connection password. Seats without a browser are released after a grace period.
 */
final class SeatManager implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(SeatManager.class);
    static final long DEFAULT_GRACE_MILLIS = 120_000;

    private final Server server;
    private final BiConsumer<WsContext, String> sender;
    private final @Nullable String seatKey;
    private final long graceMillis;
    private final Map<Integer, Seat> byPlayer = new ConcurrentHashMap<>();
    private final Map<String, Seat> byToken = new ConcurrentHashMap<>();
    private final ScheduledExecutorService sweeper = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway seat sweeper");
        thread.setDaemon(true);
        return thread;
    });

    SeatManager(Server server, BiConsumer<WsContext, String> sender, @Nullable String seatKey, long graceMillis) {
        this.server = server;
        this.sender = sender;
        this.seatKey = ((seatKey == null) || seatKey.isEmpty()) ? null : seatKey;
        this.graceMillis = graceMillis;
        sweeper.scheduleWithFixedDelay(this::sweep, 1, 1, TimeUnit.SECONDS);
    }

    boolean requiresKey() {
        return seatKey != null;
    }

    /**
     * Opens a seat for the player with this id (or, if {@code playerId} is null, this name). Blocks while the seat's
     * client connects (up to {@link Seat#CONNECT_TIMEOUT_MILLIS}); call it off the socket thread.
     */
    Seat claim(@Nullable Integer playerId, @Nullable String playerName, @Nullable String key)
          throws SeatException, InterruptedException {
        if ((seatKey != null) && ((key == null) || !MessageDigest.isEqual(seatKey.getBytes(StandardCharsets.UTF_8),
              key.getBytes(StandardCharsets.UTF_8)))) {
            throw new SeatException("bad-key", "This gateway needs the right seat key to take a seat");
        }
        Player[] found = new Player[1];
        server.runUnderServerLock(() -> {
            for (Player player : server.getGame().getPlayersList()) {
                if ((playerId != null) ? (player.getId() == playerId) : player.getName().equals(playerName)) {
                    found[0] = player;
                }
            }
        });
        Player player = found[0];
        if (player == null) {
            throw new SeatException("no-such-seat", "There is no player " + ((playerId != null) ? "#" + playerId
                  : "'" + playerName + "'") + " in this game");
        }
        if (!player.isGhost() || byPlayer.containsKey(player.getId())) {
            throw new SeatException("seat-taken", player.getName() + " is already being played");
        }
        Seat seat = Seat.open(player, MMConstants.LOCALHOST_IP, server.getPort(),
              () -> (server.getGame() instanceof Game game) ? game.getUUIDString() : "", sender);
        if (byPlayer.putIfAbsent(seat.playerId(), seat) != null) {
            seat.close();
            throw new SeatException("seat-taken", player.getName() + " is already being played");
        }
        byToken.put(seat.token(), seat);
        return seat;
    }

    @Nullable Seat byToken(String token) {
        return (token == null) ? null : byToken.get(token);
    }

    void release(Seat seat) {
        byPlayer.remove(seat.playerId(), seat);
        byToken.remove(seat.token(), seat);
        seat.close();
    }

    List<Seat> seats() {
        return new ArrayList<>(byPlayer.values());
    }

    /** Releases seats whose browser has been gone for the grace period, and seats whose client lost the server. */
    private void sweep() {
        for (Seat seat : seats()) {
            try {
                if (seat.isOrphanedFor(graceMillis)) {
                    LOGGER.info("Releasing seat {}: no browser for {} s", seat.playerName(), graceMillis / 1000);
                    release(seat);
                }
            } catch (RuntimeException e) {
                LOGGER.error(e, "Seat sweep failed for {}", seat.playerName());
            }
        }
    }

    @Override
    public void close() {
        sweeper.shutdownNow();
        for (Seat seat : seats()) {
            release(seat);
        }
    }
}
