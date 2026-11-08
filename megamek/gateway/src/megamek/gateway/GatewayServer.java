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
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.databind.JsonNode;
import io.javalin.Javalin;
import io.javalin.http.staticfiles.Location;
import io.javalin.websocket.WsContext;
import megamek.logging.MMLogger;

/**
 * The web gateway's transport: an embedded Javalin (Jetty) server that serves the spectator client (the Vite build of
 * {@code gateway/client}, when it was packaged), the static spectator test page and a read-only WebSocket at
 * {@code /ws}. It knows nothing about the game; {@link GameBridge} feeds it snapshots.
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
    private final Map<WsContext, Integer> spectators = new ConcurrentHashMap<>();
    private final AtomicInteger spectatorIds = new AtomicInteger();
    private final ExecutorService sender = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway sender");
        thread.setDaemon(true);
        return thread;
    });

    private volatile String latestSnapshot;
    private volatile String latestBoards;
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
                });
            }
            config.jetty.modifyWebSocketServletFactory(factory -> factory.setIdleTimeout(Duration.ofMinutes(30)));
        });

        // The spectator client when it was built into the jar; otherwise the spike's test page.
        app.get("/", ctx -> {
            if (clientIndex != null) {
                ctx.header("Cache-Control", "no-cache");
                ctx.html(clientIndex);
            } else {
                ctx.redirect(TEST_PAGE);
            }
        });
        app.get("/state", ctx -> {
            String snapshot = latestSnapshot;
            ctx.contentType("application/json");
            ctx.result(snapshot != null ? snapshot : Frames.error("no-state", "No game state published yet"));
        });
        app.get("/health", ctx -> ctx.json(Map.of("ok", true, "spectators", spectators.size(),
              "gameAttached", gameAttached.getAsBoolean())));

        app.ws(WS_PATH, ws -> {
            ws.onConnect(ctx -> {
                ctx.enableAutomaticPings(15, TimeUnit.SECONDS);
                int id = spectatorIds.incrementAndGet();
                spectators.put(ctx, id);
                LOGGER.info("Spectator {} connected from {}", id, ctx.session.getRemoteAddress());
                send(ctx, Frames.hello(id, gameAttached.getAsBoolean()));
                sendLatest(ctx);
            });
            ws.onClose(ctx -> {
                Integer id = spectators.remove(ctx);
                LOGGER.info("Spectator {} disconnected ({})", id, ctx.status());
            });
            ws.onError(ctx -> {
                spectators.remove(ctx);
                LOGGER.warn("Spectator socket error: {}", String.valueOf(ctx.error()));
            });
            ws.onMessage(ctx -> handleMessage(ctx, ctx.message()));
        });

        app.start(bindHost, requestedPort);
        LOGGER.info("Web gateway listening on http://{}:{}{} (WebSocket {}; {})", bindHost, port(),
              clientIndex != null ? "/" : TEST_PAGE, WS_PATH,
              clientIndex != null ? "spectator client" : "spectator client not built, serving the test page");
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

    /** Spectators are read-only: only {@code ping} and {@code resync} requests are understood. */
    private void handleMessage(WsContext ctx, String message) {
        String type;
        try {
            JsonNode node = Frames.MAPPER.readTree(message);
            type = node.path("type").asText("");
        } catch (Exception e) {
            send(ctx, Frames.error("bad-json", "Frames must be JSON objects with a 'type' field"));
            return;
        }
        switch (type) {
            case "ping" -> send(ctx, Frames.pong());
            case "resync" -> {
                if (latestSnapshot == null) {
                    send(ctx, Frames.error("no-state", "No game state published yet"));
                } else {
                    sendLatest(ctx);
                }
            }
            default -> send(ctx, Frames.error("read-only",
                  "This gateway is a read-only spectator feed; '" + type + "' is not accepted"));
        }
    }

    /** The latest board frame (if any), then the latest state, so a state never arrives before its map. */
    private void sendLatest(WsContext ctx) {
        String boards = latestBoards;
        String snapshot = latestSnapshot;
        if (boards != null) {
            send(ctx, boards);
        }
        if (snapshot != null) {
            send(ctx, snapshot);
        }
    }

    /** Stores the board frame (sent to every later connection) and broadcasts it to all current spectators. */
    public void publishBoards(String boardsJson) {
        latestBoards = boardsJson;
        broadcast(boardsJson);
    }

    /** Stores the snapshot (sent to every later connection) and broadcasts it to all current spectators. */
    public void publishSnapshot(String snapshotJson) {
        latestSnapshot = snapshotJson;
        broadcast(snapshotJson);
    }

    public void broadcast(String frame) {
        for (WsContext ctx : spectators.keySet()) {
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
                LOGGER.warn("Dropping spectator after failed send: {}", e.getMessage());
                spectators.remove(ctx);
            }
        });
    }

    public void setGameAttachedSupplier(BooleanSupplier gameAttached) {
        this.gameAttached = gameAttached;
    }

    public String latestSnapshot() {
        return latestSnapshot;
    }

    public String latestBoards() {
        return latestBoards;
    }

    public int spectatorCount() {
        return spectators.size();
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
        sender.shutdownNow();
    }
}
