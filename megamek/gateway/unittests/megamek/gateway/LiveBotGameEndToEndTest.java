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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.ObjectInputFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The whole spike in one test: a real dedicated {@link Server}, the sample scenario loaded into it, Princess bots
 * playing it, and a WebSocket spectator receiving the frames. Needs the staged data/ directory (units, boards), like
 * the engine's own data-reading tests. Takes ~10-60 s depending on how long Princess thinks.
 */
class LiveBotGameEndToEndTest {

    private static final File SCENARIO = new File("gateway/scenarios/GatewaySpikeDuel.mms");

    private final ObjectMapper mapper = new ObjectMapper();
    private Server server;
    private GatewayServer gateway;
    private GameBridge bridge;
    private ScenarioSeeder seeder;

    @BeforeAll
    static void installSerialFilter() {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    @AfterEach
    void tearDown() {
        if (seeder != null) {
            seeder.disconnectClients();
        }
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
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void spectatorSeesABotGameAdvance() throws Exception {
        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        server = new Server(null, port, new TWGameManager(), false, "", null, true);
        gateway = new GatewayServer("127.0.0.1", 0).start();
        bridge = new GameBridge(server, gateway).start();

        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        HttpClient.newHttpClient().newWebSocketBuilder()
              .buildAsync(URI.create("ws://127.0.0.1:" + gateway.port() + GatewayServer.WS_PATH), collector(frames))
              .get(10, TimeUnit.SECONDS);

        seeder = new ScenarioSeeder(server);
        seeder.load(SCENARIO);
        bridge.syncNow();
        seeder.connectBots(12, 0);

        List<JsonNode> states = new ArrayList<>();
        List<JsonNode> boardFrames = new ArrayList<>();
        List<JsonNode> attackFrames = new ArrayList<>();
        Set<String> seenUnitStates = new TreeSet<>();
        Set<String> phases = new TreeSet<>();
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(3);
        while (System.currentTimeMillis() < deadline) {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            if (frame == null) {
                continue;
            }
            JsonNode node = mapper.readTree(frame);
            if ("board".equals(node.get("type").asText())) {
                boardFrames.add(node);
                continue;
            }
            if (!"state".equals(node.get("type").asText())) {
                continue;
            }
            assertTrue(!boardFrames.isEmpty(), "the board frame arrives before the first state");
            assertEquals(boardFrames.getLast().get("revision").asLong(), node.get("boardRevision").asLong());
            states.add(node);
            phases.add(node.get("phase").asText());
            if (!node.get("attacks").isEmpty()) {
                attackFrames.add(node);
            }
            String signature = unitSignature(node);
            if (!signature.isEmpty()) {
                seenUnitStates.add(signature);
            }
            // Enough seen: both phases, structured attacks, and the units' state changing (Princess may stand still
            // and miss for a round or two, so stopping at the first attack is not enough).
            if (phases.contains("firing") && node.get("round").asInt() >= 2 && !attackFrames.isEmpty()
                  && (seenUnitStates.size() > 1)) {
                break;
            }
        }

        assertTrue(phases.contains("movement") && phases.contains("firing"),
              "expected movement and firing phases, saw " + phases);
        for (int i = 1; i < states.size(); i++) {
            assertTrue(states.get(i).get("seq").asLong() > states.get(i - 1).get("seq").asLong(), "seq must increase");
        }

        JsonNode last = states.getLast();
        assertEquals(16, last.get("boards").get(0).get("width").asInt());
        assertEquals(17, last.get("boards").get(0).get("height").asInt());
        JsonNode board = boardFrames.getLast().get("boards").get(0);
        assertEquals(16 * 17, board.get("hexes").size());
        Set<String> names = new TreeSet<>();
        for (JsonNode unit : last.get("units")) {
            names.add(unit.get("name").asText());
            assertNotNull(unit.get("pilot"));
        }
        assertTrue(names.containsAll(Set.of("Rifleman RFL-3N", "Marauder MAD-3R")), names.toString());
        assertTrue(states.stream().anyMatch(s -> !s.get("log").isEmpty()), "game log lines expected");
        // Princess fires once the 'Meks close in; the attacks come back structured, read from the engine's reports.
        boolean sawAttack = false;
        for (JsonNode state : attackFrames) {
            Set<Integer> unitIds = new TreeSet<>();
            state.get("units").forEach(u -> unitIds.add(u.get("id").asInt()));
            for (JsonNode attack : state.get("attacks")) {
                sawAttack = true;
                assertTrue(unitIds.contains(attack.get("attackerId").asInt()), attack.toString());
                assertTrue(!attack.get("weapon").asText("").isBlank(), attack.toString());
                if (attack.get("damage").asInt() > 0) {
                    assertEquals(Boolean.TRUE, attack.get("hit").asBoolean(), attack.toString());
                }
            }
        }
        if (System.getProperty("gateway.dumpAttacks") != null && !attackFrames.isEmpty()) {
            StringBuilder dump = new StringBuilder(attackFrames.getLast().get("attacks").toPrettyString());
            for (JsonNode frame : boardFrames) {
                dump.append("\nboard frame rev ").append(frame.get("revision")).append(" game ")
                      .append(frame.get("gameId")).append(" boards ").append(frame.get("boards").size());
                if (frame.get("boards").size() > 0) {
                    dump.append(" first hexes ").append(frame.get("boards").get(0).get("hexes").get(0));
                }
            }
            java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("gateway.dumpAttacks")),
                  dump.toString());
        }
        assertTrue(sawAttack, "expected structured attacks in the firing phases");
        // Hexes are sent when a map changes, not in every frame.
        assertTrue(boardFrames.size() * 4 < states.size(), "board frames: " + boardFrames.size() + " for "
              + states.size() + " states");

        // The units' state actually changes over the game (movement, facing, damage or heat - whatever Princess did).
        assertTrue(seenUnitStates.size() > 1, "expected unit state to change over the game, saw " + seenUnitStates);
    }

    private static String unitSignature(JsonNode state) {
        StringBuilder signature = new StringBuilder();
        for (JsonNode unit : state.get("units")) {
            if (!unit.get("pos").isNull()) {
                signature.append(unit.get("id")).append(unit.get("pos")).append(unit.get("facing"))
                      .append(unit.get("armorRemaining")).append(unit.get("heat")).append(';');
            }
        }
        return signature.toString();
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
