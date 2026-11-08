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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.enums.GamePhase;
import megamek.common.game.Game;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Frames must reach spectators in game order. Reproduces the race seen live: a debounced snapshot is waiting for the
 * server lock while the game thread (holding the lock) steps through several phases and queues an immediate snapshot
 * for each. Before the fix, the debounced snapshot - built last, from the newest state - was published first, so a
 * spectator saw end_report, then physical, end, end_report.
 */
class GameBridgeOrderingTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private Server server;
    private GatewayServer gateway;
    private GameBridge bridge;

    @AfterEach
    void tearDown() {
        if (bridge != null) {
            bridge.close();
        }
        if (gateway != null) {
            gateway.close();
        }
        if (server != null) {
            server.die();
        }
    }

    @Test
    @Timeout(value = 1, unit = TimeUnit.MINUTES)
    void debouncedSnapshotNeverOvertakesQueuedPhaseSnapshots() throws Exception {
        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        server = new Server(null, port, new TWGameManager(), false, "", null, true);
        gateway = new GatewayServer("127.0.0.1", 0).start();
        bridge = new GameBridge(server, gateway).start();

        Game game = SampleGames.twoUnitGame();
        game.setPhase(GamePhase.FIRING);
        server.runUnderServerLock(() -> server.setGame(game));
        bridge.syncNow();

        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        HttpClient.newHttpClient().newWebSocketBuilder()
              .buildAsync(URI.create("ws://127.0.0.1:" + gateway.port() + GatewayServer.WS_PATH), collector(frames))
              .get(10, TimeUnit.SECONDS);
        // hello (+ the attach snapshot, if one was published already)
        drain(frames, 1000);

        server.runUnderServerLock(() -> {
            // A unit update asks for a debounced snapshot; its builder then blocks on this lock.
            bridge.requestSnapshot();
            sleep(GameBridge.DEBOUNCE_MILLIS * 4);
            // Meanwhile "the game thread" steps through three phases, each queueing an immediate snapshot.
            game.setPhase(GamePhase.PHYSICAL);
            game.setPhase(GamePhase.END);
            game.setPhase(GamePhase.END_REPORT);
        });

        List<String> phases = new ArrayList<>();
        for (String frame : drain(frames, 1500)) {
            JsonNode node = mapper.readTree(frame);
            if ("state".equals(node.get("type").asText())) {
                phases.add(node.get("phase").asText());
            }
        }
        assertEquals(List.of("physical", "end", "end_report"), phases);
    }

    private static List<String> drain(BlockingQueue<String> frames, long quietMillis) throws InterruptedException {
        List<String> drained = new ArrayList<>();
        String frame;
        while ((frame = frames.poll(quietMillis, TimeUnit.MILLISECONDS)) != null) {
            drained.add(frame);
        }
        return drained;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static WebSocket.Listener collector(BlockingQueue<String> frames) {
        return new WebSocket.Listener() {
            private final StringBuilder partial = new StringBuilder();

            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                partial.append(data);
                if (last) {
                    frames.add(partial.toString());
                    partial.setLength(0);
                }
                webSocket.request(1);
                return null;
            }
        };
    }
}
