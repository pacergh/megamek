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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** End-to-end transport check: a real WebSocket client against the embedded gateway on a random port. */
class GatewayServerTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private GatewayServer gateway;

    @BeforeEach
    void setUp() {
        gateway = new GatewayServer("127.0.0.1", 0).start();
    }

    @AfterEach
    void tearDown() {
        gateway.close();
    }

    @Test
    void spectatorGetsHelloThenBoardsThenLatestStateThenLiveUpdatesAndIsReadOnly() throws Exception {
        var game = SampleGames.twoUnitGame();
        gateway.publishBoards(Frames.toJson(ViewModelBuilder.buildBoards(game, 1)));
        gateway.publishSnapshot(Frames.toJson(ViewModelBuilder.build(game, 1, 1)));

        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
              .buildAsync(URI.create("ws://127.0.0.1:" + gateway.port() + GatewayServer.WS_PATH), collector(frames))
              .get(10, TimeUnit.SECONDS);

        JsonNode hello = next(frames);
        assertEquals("hello", hello.get("type").asText());
        assertEquals(Frames.PROTOCOL, hello.get("protocol").asText());
        assertEquals("spectator", hello.get("role").asText());
        assertTrue(hello.get("spectators").asBoolean());

        JsonNode boards = next(frames);
        assertEquals("board", boards.get("type").asText());
        assertEquals(16 * 17, boards.get("boards").get(0).get("hexes").size());

        JsonNode state = next(frames);
        assertEquals("state", state.get("type").asText());
        assertEquals(2, state.get("units").size());
        assertEquals(1, state.get("boardRevision").asInt());
        assertTrue(state.get("boards").get(0).get("hexes") == null, "state frames carry no hexes");

        gateway.publishSnapshot(ViewModelBuilder.buildJson(SampleGames.twoUnitGame(), 2));
        assertEquals(2, next(frames).get("seq").asInt());

        socket.sendText("{\"type\":\"move\",\"unit\":101}", true).get(5, TimeUnit.SECONDS);
        JsonNode error = next(frames);
        assertEquals("error", error.get("type").asText());
        assertEquals("read-only", error.get("code").asText());

        socket.sendText("{\"type\":\"ping\"}", true).get(5, TimeUnit.SECONDS);
        assertEquals("pong", next(frames).get("type").asText());

        // This gateway has no engine behind it, so there are no seats to take.
        socket.sendText("{\"type\":\"join\",\"player\":\"Alice\"}", true).get(5, TimeUnit.SECONDS);
        assertEquals("no-seats", next(frames).get("code").asText());

        socket.sendText("{\"type\":\"resync\"}", true).get(5, TimeUnit.SECONDS);
        assertEquals("board", next(frames).get("type").asText());
        assertEquals("state", next(frames).get("type").asText());

        assertEquals(1, gateway.spectatorCount());
        assertEquals(1, gateway.connectionCount());
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
    }

    @Test
    void servesTheSpectatorPageAndStateOverHttp() throws Exception {
        gateway.publishSnapshot(ViewModelBuilder.buildJson(SampleGames.twoUnitGame(), 5));
        HttpClient http = HttpClient.newHttpClient();
        HttpResponse<String> page = http.send(HttpRequest.newBuilder(
              URI.create("http://127.0.0.1:" + gateway.port() + GatewayServer.TEST_PAGE)).build(),
              HttpResponse.BodyHandlers.ofString());
        assertEquals(200, page.statusCode());
        assertTrue(page.body().contains("new WebSocket"));

        HttpResponse<String> state = http.send(HttpRequest.newBuilder(
              URI.create("http://127.0.0.1:" + gateway.port() + "/state")).build(),
              HttpResponse.BodyHandlers.ofString());
        assertEquals(5, mapper.readTree(state.body()).get("seq").asInt());
    }

    @Test
    void withoutSpectatorsAConnectionGetsNoFramesUntilItTakesASeat() throws Exception {
        gateway.close();
        gateway = new GatewayServer("127.0.0.1", 0);
        gateway.setSpectatorsAllowed(false);
        gateway.start();
        var game = SampleGames.twoUnitGame();
        gateway.publishBoards(Frames.toJson(ViewModelBuilder.buildBoards(game, 1)));
        gateway.publishSnapshot(Frames.toJson(ViewModelBuilder.build(game, 1, 1)));

        BlockingQueue<String> frames = new LinkedBlockingQueue<>();
        WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
              .buildAsync(URI.create("ws://127.0.0.1:" + gateway.port() + GatewayServer.WS_PATH), collector(frames))
              .get(10, TimeUnit.SECONDS);
        JsonNode hello = next(frames);
        assertEquals("none", hello.get("role").asText());
        socket.sendText("{\"type\":\"resync\"}", true).get(5, TimeUnit.SECONDS);
        assertEquals("no-state", next(frames).get("code").asText());
        assertEquals(0, gateway.spectatorCount());
        HttpResponse<String> state = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
              URI.create("http://127.0.0.1:" + gateway.port() + "/state")).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals("error", mapper.readTree(state.body()).get("type").asText());
        socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye").get(5, TimeUnit.SECONDS);
    }

    /** "/" serves the spectator client when it was built into the resources, else redirects to the test page. */
    @Test
    void rootServesTheClientOrFallsBackToTheTestPage() throws Exception {
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
        String base = "http://127.0.0.1:" + gateway.port();
        HttpResponse<String> root = http.send(HttpRequest.newBuilder(URI.create(base + "/")).build(),
              HttpResponse.BodyHandlers.ofString());
        if (gateway.servesClient()) {
            assertEquals(200, root.statusCode());
            assertTrue(root.body().contains("<title>MegaMek Spectator</title>"), root.body());
            Matcher asset = Pattern.compile("src=\"\\./(assets/[^\"]+\\.js)\"").matcher(root.body());
            assertTrue(asset.find(), "client index.html references its script bundle");
            HttpResponse<String> script = http.send(HttpRequest.newBuilder(URI.create(base + "/" + asset.group(1)))
                  .build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, script.statusCode());
            assertTrue(root.headers().firstValue("Content-Type").orElse("").contains("charset=utf-8"),
                  root.headers().toString());
            assertTrue(script.headers().firstValue("Cache-Control").orElse("").contains("immutable"),
                  "hashed assets are cached for good: " + script.headers());
        } else {
            assertEquals(302, root.statusCode());
            assertEquals(GatewayServer.TEST_PAGE, root.headers().firstValue("Location").orElse(""));
        }
        // The spike's test page stays available as a fallback either way.
        HttpResponse<String> testPage = http.send(HttpRequest.newBuilder(URI.create(base + GatewayServer.TEST_PAGE))
              .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, testPage.statusCode());
    }

    private JsonNode next(BlockingQueue<String> frames) throws Exception {
        String frame = frames.poll(10, TimeUnit.SECONDS);
        assertNotNull(frame, "timed out waiting for a frame");
        return mapper.readTree(frame);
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
