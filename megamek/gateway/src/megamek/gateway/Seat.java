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

import java.lang.reflect.InvocationTargetException;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import javax.swing.SwingUtilities;

import io.javalin.websocket.WsContext;
import megamek.common.Player;
import megamek.common.enums.GamePhase;
import megamek.common.event.GameListener;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.event.GameTurnChangeEvent;
import megamek.common.game.Game;
import megamek.common.game.GameTurn;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * One browser player's seat: a {@link SeatClient} holding the player's slot on the server, a {@link GameBridge} that
 * turns that client's (server-filtered) game into the player's own {@link Feed}, and a resume token. The browser
 * connections watching the seat are its owners; a seat without owners is kept for a grace period so a reload or a
 * dropped connection can resume it, then released (the player becomes a ghost seat again).
 */
final class Seat implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(Seat.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    static final long CONNECT_TIMEOUT_MILLIS = 10_000;

    private final int playerId;
    private final String playerName;
    private final String token = newToken();
    private final SeatClient client;
    private final Feed feed;
    private final GameBridge bridge;
    private final Set<WsContext> owners = ConcurrentHashMap.newKeySet();
    private final CommandHandler commands;
    private volatile long orphanedSince = System.currentTimeMillis();
    private volatile boolean conceded;
    private volatile boolean closed;
    /** Listens to the seat's game while a conceded seat plays out the game; null otherwise. Client thread only. */
    private GameListener playOut;
    /**
     * Sends the play-out's packets. Never the client thread: the client's send methods synchronize on the client,
     * which {@code die()} holds while it notifies listeners, so a send there could wedge the thread every seat's
     * packets are applied on.
     */
    private final ExecutorService playOutSender = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway seat play-out");
        thread.setDaemon(true);
        return thread;
    });

    private Seat(int playerId, String playerName, SeatClient client, Feed feed, GameBridge bridge) {
        this.playerId = playerId;
        this.playerName = playerName;
        this.client = client;
        this.feed = feed;
        this.bridge = bridge;
        this.commands = new CommandHandler(client);
    }

    /**
     * Connects a client for {@code player} and waits until the server has given it that player's slot.
     *
     * @param serverGameId the server's game id (a client-side game has its own, so the seat reports the server's)
     *
     * @throws SeatException when the server gave the connection a different slot (the seat was taken meanwhile)
     */
    static Seat open(Player player, String host, int port, Supplier<String> serverGameId,
          BiConsumer<WsContext, String> sender) throws SeatException, InterruptedException {
        SeatClient client = new SeatClient(player.getName(), host, port);
        if (!client.connect()) {
            throw new SeatException("join-failed", "Could not connect to the game server for " + player.getName());
        }
        long deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MILLIS;
        while ((client.getLocalPlayer() == null) && (System.currentTimeMillis() < deadline)) {
            Thread.sleep(20);
        }
        Player local = client.getLocalPlayer();
        if ((local == null) || (local.getId() != player.getId()) || !local.getName().equals(player.getName())) {
            client.die();
            throw new SeatException("seat-taken", "The seat of " + player.getName() + " was taken by someone else");
        }
        Feed feed = new Feed("seat " + player.getName(), sender);
        GameBridge bridge = new GameBridge(source(client, serverGameId), feed);
        Seat seat = new Seat(player.getId(), player.getName(), client, feed, bridge);
        bridge.start();
        LOGGER.info("Browser seat opened for {} (#{})", player.getName(), player.getId());
        return seat;
    }

    /** The seat's client game, read on the Swing event thread, which is where the client applies server packets. */
    private static GameSource source(SeatClient client, Supplier<String> serverGameId) {
        return new GameSource() {
            @Override
            public Game currentGame() {
                return client.getGame();
            }

            @Override
            public void runLocked(Runnable action) {
                onClientThread(action);
            }

            @Override
            public String gameId(Game game) {
                return serverGameId.get();
            }

            @Override
            public boolean isServerGame() {
                return false;
            }

            @Override
            public String name() {
                return "seat " + client.getName();
            }
        };
    }

    /** Runs {@code action} on the thread that applies server packets to seat clients (and returns its failure). */
    static void onClientThread(Runnable action) {
        if (SwingUtilities.isEventDispatchThread()) {
            action.run();
            return;
        }
        try {
            SwingUtilities.invokeAndWait(action);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted waiting for the client thread", e);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new IllegalStateException(cause);
        }
    }

    private static String newToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    int playerId() {
        return playerId;
    }

    String playerName() {
        return playerName;
    }

    String token() {
        return token;
    }

    SeatClient client() {
        return client;
    }

    Feed feed() {
        return feed;
    }

    /** Turns this seat's browser requests into engine queries and client packets. */
    CommandHandler commands() {
        return commands;
    }

    /**
     * After its player conceded: from now on the seat ends its own turns without orders and confirms every phase that
     * waits for "done", like an idle bot, so the engine's forced victory reaches the victory phase even when the
     * browser has gone back to the campaign manager. (A deployment turn can't be passed; Solaris bouts walk on in the
     * movement phase instead.)
     */
    void playOutConceded() {
        if (conceded) {
            return;
        }
        conceded = true;
        onClientThread(() -> {
            playOut = new GameListenerAdapter() {
                @Override
                public void gamePhaseChange(GamePhaseChangeEvent event) {
                    SwingUtilities.invokeLater(Seat.this::playOutTurn);
                }

                @Override
                public void gameTurnChange(GameTurnChangeEvent event) {
                    SwingUtilities.invokeLater(Seat.this::playOutTurn);
                }
            };
            client.getGame().addGameListener(playOut);
        });
        SwingUtilities.invokeLater(this::playOutTurn);
    }

    boolean conceded() {
        return conceded;
    }

    /**
     * On the client thread: decides what the conceded player does now ("done" in a phase without turns, a pass on
     * this player's turn) and has {@link #playOutSender} send it. Stops for good once the game is over (victory, or
     * a reset to the lobby) or the seat is closed.
     */
    private void playOutTurn() {
        if (closed || (playOut == null)) {
            return;
        }
        Game game = client.getGame();
        GamePhase phase = game.getPhase();
        if (phase.isVictory() || phase.isLounge()) {
            game.removeGameListener(playOut);
            playOut = null;
            return;
        }
        if (!phase.usesTurns()) {
            sendPlayOut(() -> client.sendDone(true));
            return;
        }
        GameTurn turn = game.getTurn();
        if ((turn != null) && turn.isValid(playerId, game)) {
            Entity entity = game.getFirstEntity(turn);
            Runnable pass = (entity == null) ? null : CommandHandler.passAction(client, game, entity);
            if (pass != null) {
                sendPlayOut(pass);
            }
        }
    }

    private void sendPlayOut(Runnable send) {
        playOutSender.execute(() -> {
            if (!closed) {
                send.run();
            }
        });
    }

    void addOwner(WsContext ctx) {
        owners.add(ctx);
        feed.subscribe(ctx);
    }

    void removeOwner(WsContext ctx) {
        owners.remove(ctx);
        feed.unsubscribe(ctx);
        if (owners.isEmpty()) {
            orphanedSince = System.currentTimeMillis();
        }
    }

    boolean isOrphanedFor(long millis) {
        return owners.isEmpty() && (System.currentTimeMillis() - orphanedSince >= millis);
    }

    boolean isConnected() {
        return client.isConnected();
    }

    @Override
    public void close() {
        closed = true;
        playOutSender.shutdownNow();
        bridge.close();
        try {
            client.die();
        } catch (RuntimeException e) {
            LOGGER.warn("Seat {} did not close cleanly: {}", playerName, e.getMessage());
        }
        LOGGER.info("Browser seat closed for {} (#{})", playerName, playerId);
    }

    /** A seat could not be opened; {@code code} is the error frame code sent to the browser. */
    static final class SeatException extends Exception {
        private final String code;

        SeatException(String code, String message) {
            super(message);
            this.code = code;
        }

        String code() {
            return code;
        }
    }
}
