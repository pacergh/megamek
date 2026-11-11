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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.ObjectInputFilter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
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
 * The Solaris VII play-UI readout (D3) live: a real server, Princess on both sides of the point-blank close duel, and a
 * spectator socket. Every round's frames carry the initiative rolls; the additive {@code hits} key carries each hit's
 * location and the armor/structure the engine reported left there — never more than the frame's own location armor
 * shows afterwards (armor only goes down) — and every hit names an attack of the same frame. Set
 * {@code -PgatewayDumpReadout=FILE} to keep the frames for the report.
 */
class PlayReadoutLiveTest {

    private static final File SCENARIO = new File("gateway/scenarios/GatewayTestCloseDuel.mms");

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
    void framesCarryInitiativeAndTheEnginesArmorLeftPerHit() throws Exception {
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

        List<JsonNode> withHits = new ArrayList<>();
        Map<Integer, Boolean> initiativeByRound = new HashMap<>();
        List<String> phasesSeen = new ArrayList<>();
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(3);
        while (System.currentTimeMillis() < deadline) {
            String frame = frames.poll(5, TimeUnit.SECONDS);
            if (frame == null) {
                continue;
            }
            JsonNode node = mapper.readTree(frame);
            if (!"state".equals(node.get("type").asText())) {
                continue;
            }
            int round = node.get("round").asInt();
            String phase = node.get("phase").asText();
            phasesSeen.add(round + ":" + phase);
            if (round >= 1 && ("movement".equals(phase) || "firing".equals(phase))) {
                initiativeByRound.merge(round, node.has("initiative") && node.get("initiative").size() >= 2, Boolean::logicalOr);
            }
            if (node.has("hits")) {
                withHits.add(node);
            }
            // A victory frame only ends the watch once this game's turns were seen (a stale lobby/victory frame
            // can arrive before the scenario starts).
            if (("victory".equals(phase) && !initiativeByRound.isEmpty()) || (withHits.size() >= 3 && initiativeByRound.size() >= 2)) {
                break;
            }
        }

        assertFalse(initiativeByRound.isEmpty(), "expected turn phases, saw " + phasesSeen);
        initiativeByRound.forEach((round, seen) -> assertTrue(seen, "round " + round + " frames carry both sides' initiative"));
        assertFalse(withHits.isEmpty(), "the close duel lands hits");
        boolean sawArmorLeft = false;
        for (JsonNode state : withHits) {
            for (JsonNode hit : state.get("hits")) {
                int attackIndex = hit.get("attackIndex").asInt();
                boolean known = false;
                for (JsonNode attack : state.get("attacks")) {
                    known |= attack.get("index").asInt() == attackIndex && attack.get("round").asInt() == hit.get("round").asInt();
                }
                assertTrue(known, "a hit names an attack of its frame: " + hit);
                if (!hit.get("armorLeft").isNull() && !hit.get("targetId").isNull()) {
                    sawArmorLeft = true;
                    int left = hit.get("armorLeft").asInt();
                    JsonNode location = locationOf(state, hit.get("targetId").asInt(), hit.get("location").asText());
                    if (location != null) {
                        assertTrue(location.get("armor").asInt() <= left
                              || (location.get("rear") != null && !location.get("rear").isNull() && location.get("rear").asInt() <= left),
                              "the frame's armor never exceeds what the engine said was left: " + hit + " vs " + location);
                    }
                }
            }
        }
        assertTrue(sawArmorLeft, "the engine reports the armor left after a hit");
        String dump = System.getProperty("gateway.dumpReadout");
        if (dump != null) {
            JsonNode last = withHits.getLast();
            Files.writeString(Path.of(dump), mapper.writerWithDefaultPrettyPrinter().writeValueAsString(Map.of(
                  "round", last.get("round"), "phase", last.get("phase"), "initiative", last.path("initiative"),
                  "attacks", last.get("attacks"), "hits", last.get("hits"), "heatRisks", last.path("heatRisks"))));
        }
    }

    private static JsonNode locationOf(JsonNode state, int unitId, String abbr) {
        for (JsonNode unit : state.get("units")) {
            if (unit.get("id").asInt() == unitId && unit.get("locations").isArray()) {
                for (JsonNode location : unit.get("locations")) {
                    if (abbr.equals(location.get("abbr").asText())) {
                        return location;
                    }
                }
            }
        }
        return null;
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
