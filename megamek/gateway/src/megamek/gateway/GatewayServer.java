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

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import jakarta.annotation.Nullable;

import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import io.javalin.websocket.WsContext;
import megamek.logging.MMLogger;

/**
 * The web gateway's transport: an embedded Javalin (Jetty) server that serves the web client (the Vite build of
 * {@code gateway/client}, when it was packaged), the static spectator test page and the WebSocket at {@code /ws}. It
 * knows nothing about the game: {@link GameBridge}s feed it snapshots through {@link Feed}s.
 *
 * <p>Every connection starts as a spectator on the omniscient spectator feed (unless spectators are disabled). A
 * {@code join} request takes a player's seat through the {@link SeatManager}; the connection then follows that
 * seat's own feed, which the server filtered for that player. {@code resume} re-attaches to a seat by its token
 * (reload, dropped connection), {@code leave} gives the seat back.</p>
 *
 * <p>A Solaris VII bout with human seats ({@link S7Seats}) closes both doors to strangers: the omniscient feed (and
 * {@code /state}) only for a connection that opened {@code /ws?watch=<spectator token>}, and a seat only with its
 * join token ({@code join} with {@code token}). A watcher stays read-only: commands are refused.</p>
 *
 * <p>All socket writes go through one single-threaded executor, because Jetty's blocking {@code sendString} must
 * not be called concurrently on one session, and so the game thread never waits on a slow browser.</p>
 */
public final class GatewayServer implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(GatewayServer.class);

    public static final int DEFAULT_PORT = 8080;
    public static final String WS_PATH = "/ws";
    public static final String TEST_PAGE = "/spectator-test.html";
    /** Classpath directory of the built spectator client (gateway/client/dist, copied in by gateway.gradle). */
    static final String CLIENT_DIR = "/megamek/gateway/client";

    private final int requestedPort;
    private final String bindHost;
    private final Map<WsContext, Session> sessions = new ConcurrentHashMap<>();
    private final AtomicInteger connectionIds = new AtomicInteger();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway sender");
        thread.setDaemon(true);
        return thread;
    });
    /** Seat claims block while a client connects to the server, so they run here rather than on a socket thread. */
    private final ExecutorService seatWorker = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway seat claims");
        thread.setDaemon(true);
        return thread;
    });
    private final Feed spectatorFeed = new Feed("spectators", this::send);

    private volatile boolean spectatorsAllowed = true;
    /** A bout's spectator token: when set, only connections presenting it watch. */
    private volatile @Nullable String spectatorToken;
    private volatile @Nullable SeatManager seats;
    private String clientIndex;
    private volatile BooleanSupplier gameAttached = () -> false;
    private Javalin app;

    public GatewayServer(String bindHost, int port) {
        this.bindHost = bindHost;
        this.requestedPort = port;
    }

    public GatewayServer start() {
        clientIndex = loadClientIndex();
        app = Javalin.create(config -> {
            config.showJavalinBanner = false;
            config.staticFiles.add(staticFiles -> {
                staticFiles.hostedPath = "/";
                staticFiles.directory = "/megamek/gateway/web";
                staticFiles.location = Location.CLASSPATH;
            });
            if (clientIndex != null) {
                config.staticFiles.add(staticFiles -> {
                    staticFiles.hostedPath = "/";
                    staticFiles.directory = CLIENT_DIR;
                    staticFiles.location = Location.CLASSPATH;
                    // Vite puts a content hash in every asset name, so a cached copy is never stale. (index.html is
                    // served by the "/" route below with no-cache.)
                    staticFiles.headers = Map.of("Cache-Control", "public, max-age=31536000, immutable");
                });
            }
            config.jetty.modifyWebSocketServletFactory(factory -> factory.setIdleTimeout(Duration.ofMinutes(30)));
        });

        // The spectator client when it was built into the jar; otherwise the spike's test page.
        app.get("/", ctx -> {
            if (clientIndex != null) {
                ctx.header("Cache-Control", "no-cache");
                ctx.contentType("text/html; charset=utf-8");
                ctx.result(clientIndex);
            } else {
                ctx.redirect(TEST_PAGE);
            }
        });
        app.get("/state", ctx -> {
            String snapshot = mayWatch(ctx.queryParam("watch")) ? spectatorFeed.latestSnapshot() : null;
            ctx.contentType("application/json");
            ctx.result(snapshot != null ? snapshot : Frames.error("no-state", "No game state published yet"));
        });
        app.get("/health", ctx -> ctx.json(Map.of("ok", true, "connections", sessions.size(),
              "gameAttached", gameAttached.getAsBoolean(),
              "seats", (seats == null) ? 0 : seats.seats().size())));

        // MegaMek's unit icons from the operator's art directory (only files an icon lookup resolved to), and the
        // art's attribution page. 404 when unit art is off.
        app.get(UnitArt.PATH + "<path>", ctx -> {
            UnitArt art = UnitArt.current();
            Path file = (art == null) ? null : art.file(ctx.pathParam("path"));
            if (file == null) {
                ctx.status(404).result("No such unit icon");
                return;
            }
            ctx.header("Cache-Control", "public, max-age=86400");
            ctx.contentType(UnitArt.contentType(file));
            ctx.result(Files.readAllBytes(file));
        });
        app.get(UnitArt.CREDITS_PATH, ctx -> {
            UnitArt art = UnitArt.current();
            if (art == null) {
                ctx.status(404).result("Unit art is not enabled on this gateway");
                return;
            }
            ctx.contentType("text/html; charset=utf-8");
            ctx.result(art.creditsHtml());
        });

        app.ws(WS_PATH, ws -> {
            ws.onConnect(ctx -> {
                ctx.enableAutomaticPings(15, TimeUnit.SECONDS);
                Session session = new Session(connectionIds.incrementAndGet());
                session.watcher = mayWatch(ctx.queryParam("watch"));
                sessions.put(ctx, session);
                LOGGER.info("Connection {} opened from {}{}", session.id, ctx.session.getRemoteAddress(),
                      (spectatorToken == null) ? "" : (session.watcher ? " (watch link)" : " (no watch link)"));
                SeatManager seatManager = seats;
                send(ctx, Frames.hello(session.id, gameAttached.getAsBoolean(), session.watcher, seatManager != null,
                      (seatManager != null) && seatManager.requiresKey(), UnitArt.enabled(),
                      (seatManager != null) && (seatManager.grants() != null), spectatorToken != null));
                if (session.watcher) {
                    session.feed = spectatorFeed;
                    spectatorFeed.subscribe(ctx);
                }
            });
            ws.onClose(ctx -> {
                Session session = sessions.remove(ctx);
                if (session != null) {
                    detach(ctx, session);
                    LOGGER.info("Connection {} closed ({})", session.id, ctx.status());
                }
            });
            ws.onError(ctx -> {
                Session session = sessions.remove(ctx);
                if (session != null) {
                    detach(ctx, session);
                }
                LOGGER.warn("Socket error: {}", String.valueOf(ctx.error()));
            });
            ws.onMessage(ctx -> handleMessage(ctx, ctx.message()));
        });

        app.start(bindHost, requestedPort);
        LOGGER.info("Web gateway listening on http://{}:{}{} (WebSocket {}; {})", bindHost, port(),
              clientIndex != null ? "/" : TEST_PAGE, WS_PATH,
              clientIndex != null ? "web client" : "web client not built, serving the test page");
        return this;
    }

    /** @return the built client's index.html, or null when the client was not packaged */
    private static String loadClientIndex() {
        try (InputStream in = GatewayServer.class.getResourceAsStream(CLIENT_DIR + "/index.html")) {
            return (in == null) ? null : new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.warn("Could not read the spectator client's index.html: {}", e.getMessage());
            return null;
        }
    }

    /** @return true when the built spectator client is served at {@code /} */
    public boolean servesClient() {
        return clientIndex != null;
    }

    /** What one WebSocket connection is following: the spectator feed, a seat's feed, or nothing yet. */
    private static final class Session {
        final int id;
        volatile @Nullable Feed feed;
        volatile @Nullable Seat seat;
        volatile boolean claiming;
        /** Whether this connection may follow the omniscient feed (always, unless the bout has a watch link). */
        volatile boolean watcher;

        Session(int id) {
            this.id = id;
        }
    }

    private void detach(WsContext ctx, Session session) {
        Feed feed = session.feed;
        if (feed != null) {
            feed.unsubscribe(ctx);
        }
        Seat seat = session.seat;
        if (seat != null) {
            seat.removeOwner(ctx);
        }
        session.feed = null;
        session.seat = null;
    }

    private void handleMessage(WsContext ctx, String message) {
        JsonNode node;
        String type;
        try {
            node = Frames.MAPPER.readTree(message);
            type = node.path("type").asText("");
        } catch (Exception e) {
            send(ctx, Frames.error("bad-json", "Frames must be JSON objects with a 'type' field"));
            return;
        }
        Session session = sessions.get(ctx);
        if (session == null) {
            return;
        }
        switch (type) {
            case "ping" -> send(ctx, Frames.pong());
            case "resync" -> {
                Feed feed = session.feed;
                if ((feed == null) || !feed.sendLatest(ctx)) {
                    send(ctx, Frames.error("no-state", "No game state published yet"));
                }
            }
            case "join" -> join(ctx, session, node);
            case "resume" -> resume(ctx, session, node.path("token").asText(""));
            case "leave" -> leave(ctx, session);
            case "concede" -> concede(ctx, session);
            default -> {
                Seat seat = session.seat;
                if ((seat != null) && CommandHandler.TYPES.contains(type)) {
                    seat.commands().handle(type, node, frame -> send(ctx, frame));
                    return;
                }
                send(ctx, Frames.error((session.seat == null) ? "read-only" : "unknown-request",
                  (session.seat == null)
                        ? "Spectators are read-only; '" + type + "' is not accepted (join a seat first)"
                        : "Unknown request '" + type + "'"));
            }
        }
    }

    private void join(WsContext ctx, Session session, JsonNode request) {
        SeatManager manager = seats;
        if (manager == null) {
            send(ctx, Frames.error("no-seats", "This gateway does not seat players"));
            return;
        }
        if ((session.seat != null) || session.claiming) {
            send(ctx, Frames.error("already-seated", "Leave your current seat first"));
            return;
        }
        Integer playerId = request.hasNonNull("playerId") ? request.get("playerId").asInt() : null;
        String playerName = request.hasNonNull("player") ? request.get("player").asText() : null;
        String key = request.hasNonNull("key") ? request.get("key").asText() : null;
        String joinToken = request.hasNonNull("token") ? request.get("token").asText() : null;
        if ((playerId == null) && (playerName == null)) {
            send(ctx, Frames.error("bad-request", "join needs a playerId or a player name"));
            return;
        }
        session.claiming = true;
        seatWorker.execute(() -> {
            try {
                Seat seat = manager.claim(playerId, playerName, key, joinToken);
                if (!sessions.containsKey(ctx)) {
                    // The browser went away while the seat was being opened; the sweeper releases it after the grace.
                    return;
                }
                seatSession(ctx, session, seat);
            } catch (Seat.SeatException e) {
                send(ctx, Frames.error(e.code(), e.getMessage()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException e) {
                LOGGER.error(e, "Seat claim failed");
                send(ctx, Frames.error("join-failed", String.valueOf(e.getMessage())));
            } finally {
                session.claiming = false;
            }
        });
    }

    private void resume(WsContext ctx, Session session, String token) {
        SeatManager manager = seats;
        Seat seat = (manager == null) ? null : manager.byToken(token);
        if (seat == null) {
            send(ctx, Frames.error("bad-token", "No seat with that token (it may have been released)"));
            return;
        }
        if (session.seat == seat) {
            seat.feed().sendLatest(ctx);
            return;
        }
        seatSession(ctx, session, seat);
    }

    /** Moves a connection from whatever it followed onto a seat's feed. */
    private void seatSession(WsContext ctx, Session session, Seat seat) {
        detach(ctx, session);
        session.seat = seat;
        session.feed = seat.feed();
        send(ctx, Frames.joined(seat.playerId(), seat.playerName(), seat.token()));
        seat.addOwner(ctx);
    }

    private void leave(WsContext ctx, Session session) {
        Seat seat = session.seat;
        SeatManager manager = seats;
        if (seat == null) {
            send(ctx, Frames.error("not-seated", "You are not in a seat"));
            return;
        }
        detach(ctx, session);
        if (manager != null) {
            seatWorker.execute(() -> manager.release(seat));
        }
        send(ctx, Frames.left(seat.playerId()));
        if (session.watcher) {
            session.feed = spectatorFeed;
            spectatorFeed.subscribe(ctx);
        }
    }

    /** The seated player gives up the game: see {@link SeatManager#concede}. */
    private void concede(WsContext ctx, Session session) {
        Seat seat = session.seat;
        SeatManager manager = seats;
        if ((seat == null) || (manager == null)) {
            send(ctx, Frames.error("not-seated", "Only a seated player can concede"));
            return;
        }
        seatWorker.execute(() -> {
            try {
                manager.concede(seat);
                send(ctx, Frames.conceded(seat.playerId()));
            } catch (Seat.SeatException e) {
                send(ctx, Frames.error(e.code(), e.getMessage()));
            } catch (RuntimeException e) {
                LOGGER.error(e, "Concede failed for {}", seat.playerName());
                send(ctx, Frames.error("concede-failed", String.valueOf(e.getMessage())));
            }
        });
    }

    /** The omniscient feed that {@link GameBridge} fills from the server's game. */
    Feed spectatorFeed() {
        return spectatorFeed;
    }

    /** Stores the board frame (sent to every later spectator) and broadcasts it to the current ones. */
    public void publishBoards(String boardsJson) {
        spectatorFeed.publishBoards(boardsJson);
    }

    /** Stores the snapshot (sent to every later spectator) and broadcasts it to the current ones. */
    public void publishSnapshot(String snapshotJson) {
        spectatorFeed.publishSnapshot(snapshotJson);
    }

    /** Sends a frame to every connection, spectator or seated. */
    public void broadcast(String frame) {
        for (WsContext ctx : sessions.keySet()) {
            send(ctx, frame);
        }
    }

    private void send(WsContext ctx, String frame) {
        sender.execute(() -> {
            try {
                if (ctx.session.isOpen()) {
                    ctx.send(frame);
                }
            } catch (Exception e) {
                LOGGER.warn("Dropping connection after failed send: {}", e.getMessage());
                Session session = sessions.remove(ctx);
                if (session != null) {
                    detach(ctx, session);
                }
            }
        });
    }

    /** Lets browsers take player seats; without it {@code join} is refused. */
    void setSeats(@Nullable SeatManager seats) {
        this.seats = seats;
    }

    /** Creates the seat manager for {@code server}, sending through this gateway, and enables seats. */
    SeatManager newSeatManager(megamek.server.Server server, @Nullable String seatKey, long graceMillis) {
        SeatManager manager = new SeatManager(server, this::send, seatKey, graceMillis);
        setSeats(manager);
        return manager;
    }

    /**
     * Turns the omniscient spectator feed off (for hidden-information games, where it would show every player
     * everything). Connections then see nothing until they take a seat.
     */
    public void setSpectatorsAllowed(boolean allowed) {
        this.spectatorsAllowed = allowed;
    }

    /**
     * A bout's spectator token ({@link S7Seats.Grants#spectatorToken()}): from now on a connection watches only when
     * it presents it. Null opens watching to everyone again (unless spectators are off).
     */
    public void setSpectatorToken(@Nullable String token) {
        this.spectatorToken = token;
    }

    /** May a connection presenting this watch token (or none) follow the omniscient feed? */
    boolean mayWatch(@Nullable String presented) {
        if (!spectatorsAllowed) {
            return false;
        }
        String token = spectatorToken;
        return (token == null) || S7Seats.tokenEquals(token, presented);
    }

    public void setGameAttachedSupplier(BooleanSupplier gameAttached) {
        this.gameAttached = gameAttached;
    }

    public String latestSnapshot() {
        return spectatorFeed.latestSnapshot();
    }

    public String latestBoards() {
        return spectatorFeed.latestBoards();
    }

    public int spectatorCount() {
        return spectatorFeed.subscriberCount();
    }

    public int connectionCount() {
        return sessions.size();
    }

    /** @return the bound port (differs from the requested one when 0 was requested) */
    public int port() {
        return app.port();
    }

    @Override
    public void close() {
        if (app != null) {
            app.stop();
        }
        seatWorker.shutdownNow();
        sender.shutdownNow();
    }
}
