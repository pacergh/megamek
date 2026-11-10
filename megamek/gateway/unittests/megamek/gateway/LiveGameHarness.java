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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.ObjectInputFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;

/**
 * A real dedicated server with the test duel loaded, the gateway (spectator bridge + seats) in front of it, and
 * WebSocket browsers. Used by the seat, filtering and command tests. Needs the staged data/ directory.
 */
final class LiveGameHarness implements AutoCloseable {

    static final File TEST_DUEL = new File("gateway/scenarios/GatewayTestDuel.mms");
    static final int RED_UNIT = 101;
    static final int BLUE_UNIT = 201;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    final Server server;
    final GatewayServer gateway;
    final GameBridge bridge;
    final SeatManager seats;
    final ScenarioSeeder seeder;
    private final List<Browser> browsers = new ArrayList<>();

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    /**
     * @param configure runs on the loaded game under the server lock before anyone connects (game options, planetary
     *                  conditions, ...)
     */
    LiveGameHarness(File scenario, Consumer<Game> configure) throws Exception {
        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        server = new Server(null, port, new TWGameManager(), false, "", null, true);
        gateway = new GatewayServer("127.0.0.1", 0).start();
        bridge = new GameBridge(server, gateway).start();
        seats = gateway.newSeatManager(server, null, 5_000);
        seeder = new ScenarioSeeder(server);
        Game game = seeder.load(scenario);
        server.runUnderServerLock(() -> {
            // No round autosaves: they would litter savegames/, and AutosaveService.getAutosaveFilename spins forever
            // (holding the server lock) when two games autosave the same round within the same second - as
            // back-to-back tests do. Engine bug, fixed in milestone C6.
            game.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0);
            configure.accept(game);
        });
        bridge.syncNow();
    }

    Browser browser() throws Exception {
        Browser browser = new Browser(gateway.port());
        browsers.add(browser);
        return browser;
    }

    /** The seat a browser took for this player (null if none). */
    Seat seat(int playerId) {
        return seats.seats().stream().filter(s -> s.playerId() == playerId).findFirst().orElse(null);
    }

    @Override
    public void close() {
        for (Browser browser : browsers) {
            browser.close();
        }
        seats.close();
        bridge.close();
        gateway.close();
        server.die();
    }

    /** A WebSocket "browser": collects frames, sends requests. */
    static final class Browser implements AutoCloseable {
        final BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        final List<JsonNode> seen = new ArrayList<>();
        final WebSocket socket;

        Browser(int port) throws Exception {
            this(port, "");
        }

        /** @param query appended to the socket path, e.g. {@code ?watch=<token>} (a bout's watch link) */
        Browser(int port, String query) throws Exception {
            socket = HttpClient.newHttpClient().newWebSocketBuilder()
                  .buildAsync(URI.create("ws://127.0.0.1:" + port + GatewayServer.WS_PATH + query),
                        new WebSocket.Listener() {
                      private final StringBuilder partial = new StringBuilder();

                      @Override
                      public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                          partial.append(data);
                          if (last) {
                              try {
                                  frames.add(MAPPER.readTree(partial.toString()));
                              } catch (Exception e) {
                                  throw new IllegalStateException(e);
                              }
                              partial.setLength(0);
                          }
                          webSocket.request(1);
                          return null;
                      }
                  }).get(10, TimeUnit.SECONDS);
        }

        void send(String json) throws Exception {
            socket.sendText(json, true).get(5, TimeUnit.SECONDS);
        }

        /** Waits for the next frame matching {@code match}, keeping every frame seen on the way. */
        JsonNode await(Predicate<JsonNode> match, long seconds) throws InterruptedException {
            long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(seconds);
            while (System.currentTimeMillis() < deadline) {
                JsonNode frame = frames.poll(200, TimeUnit.MILLISECONDS);
                if (frame != null) {
                    seen.add(frame);
                    if (match.test(frame)) {
                        return frame;
                    }
                }
            }
            return null;
        }

        JsonNode awaitType(String type, long seconds) throws InterruptedException {
            JsonNode frame = await(f -> type.equals(f.path("type").asText()), seconds);
            assertNotNull(frame, "timed out waiting for a '" + type + "' frame; saw " + types());
            return frame;
        }

        /** Takes a seat and returns the joined frame. */
        JsonNode join(String playerName) throws Exception {
            send("{\"type\":\"join\",\"player\":\"" + playerName + "\"}");
            return await(f -> "joined".equals(f.path("type").asText()) || "error".equals(f.path("type").asText()), 20);
        }

        /** Takes a bout's seat with its join token; returns the joined (or error) frame. */
        JsonNode join(String playerName, String token) throws Exception {
            send(MAPPER.writeValueAsString(java.util.Map.of("type", "join", "player", playerName, "token", token)));
            return await(f -> "joined".equals(f.path("type").asText()) || "error".equals(f.path("type").asText()), 20);
        }

        List<String> types() {
            return seen.stream().map(f -> f.path("type").asText()).toList();
        }

        @Override
        public void close() {
            try {
                socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(2, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // already closed
            }
        }
    }

    static boolean hasUnit(JsonNode state, int unitId) {
        for (JsonNode unit : state.get("units")) {
            if (unit.get("id").asInt() == unitId) {
                return true;
            }
        }
        return false;
    }

    /** A seated browser and the latest state it saw. */
    static final class Player {
        final Browser browser;
        final int playerId;
        final int unitId;
        JsonNode state;
        final Set<String> acknowledged = new HashSet<>();
        int requests;

        Player(Browser browser, int playerId, int unitId) {
            this.browser = browser;
            this.playerId = playerId;
            this.unitId = unitId;
        }

        String nextId() {
            return "r" + (++requests);
        }

        /**
         * The seat's turn in {@code phase}, once the seat also sees its unit: a freshly opened seat can be shown the
         * turn a moment before its client has received the game's units, and a browser only orders units it sees.
         */
        boolean myTurn(String phase) {
            return (state != null) && phase.equals(state.path("phase").asText())
                  && (state.path("activePlayerId").asInt(-1) == playerId) && hasUnit(state, unitId);
        }

        /** Sends a request and waits for its reply (any other frames are kept as state updates). */
        JsonNode request(String json) throws Exception {
            String id = nextId();
            browser.send(json.replaceFirst("\\{", "{\"requestId\":\"" + id + "\","));
            JsonNode reply = browser.await(f -> {
                if ("state".equals(f.path("type").asText())) {
                    state = f;
                }
                return id.equals(f.path("requestId").asText());
            }, 30);
            assertNotNull(reply, "no reply to " + json + "; saw " + browser.types());
            return reply;
        }

        /** Reads frames for up to {@code millis}, keeping the newest state. */
        void pump(long millis) throws InterruptedException {
            long until = System.currentTimeMillis() + millis;
            while (System.currentTimeMillis() < until) {
                JsonNode f = browser.frames.poll(50, TimeUnit.MILLISECONDS);
                if (f != null) {
                    browser.seen.add(f);
                    if ("state".equals(f.path("type").asText())) {
                        state = f;
                    }
                }
            }
        }

        /** Acknowledges a non-turn phase once, through the gateway's done command. */
        void acknowledgeIfNeeded() throws Exception {
            if (state == null) {
                return;
            }
            String phase = state.path("phase").asText();
            String key = state.path("round").asInt() + ":" + phase;
            if (!isTurnPhaseName(phase) && !"lounge".equals(phase) && acknowledged.add(key)) {
                JsonNode ack = request("{\"type\":\"done\"}");
                assertTrue(ack.get("sent").asBoolean(), ack.toString());
            }
        }
    }

    static boolean isTurnPhaseName(String phase) {
        return List.of("deploy_minefields", "deployment", "movement", "firing", "physical", "targeting", "offboard",
              "pre_firing", "premovement").contains(phase);
    }

}
