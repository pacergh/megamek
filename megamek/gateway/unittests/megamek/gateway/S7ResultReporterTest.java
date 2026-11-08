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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The bout result's delivery: the manager's signature scheme, and a mock results endpoint that verifies it the way
 * the manager does (HMAC-SHA256 of the raw body, {@code X-S7-Signature: sha256=<hex>}).
 */
class S7ResultReporterTest {

    static final String SECRET = "test-shared-secret";
    private static final long[] FAST = { 50, 50, 50 };

    @TempDir
    Path temp;

    private MockEndpoint endpoint;

    @AfterEach
    void tearDown() {
        if (endpoint != null) {
            endpoint.close();
        }
    }

    @Test
    void signsLikeTheManager() {
        // RFC-style known vector for HMAC-SHA256
        assertEquals("sha256=f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8",
              S7ResultReporter.sign("key",
                    "The quick brown fox jumps over the lazy dog".getBytes(StandardCharsets.UTF_8)));
        // non-ASCII names are signed as their UTF-8 bytes, as Node's createHmac(...).update(string) does
        assertEquals(S7ResultReporter.sign(SECRET, "Zoë".getBytes(StandardCharsets.UTF_8)),
              S7ResultReporter.sign(SECRET, new byte[] { 'Z', 'o', (byte) 0xC3, (byte) 0xAB }));
    }

    @Test
    void postsASignedDocumentAndWritesTheFile() throws Exception {
        endpoint = new MockEndpoint(SECRET, () -> 200);
        Path file = temp.resolve("bout-result.json");
        String json = "{\"contract\":\"s7.bout-result/1\",\"boutId\":\"b1\",\"note\":\"Zoë\"}";
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), SECRET, file.toFile(), FAST)) {
            assertEquals(S7ResultReporter.Delivery.POSTED, reporter.submit(json).get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, endpoint.received.size());
        assertEquals(0, endpoint.upgradeRequests.get(), "plain HTTP/1.1, no h2c upgrade offer");
        MockEndpoint.Request request = endpoint.received.getFirst();
        assertTrue(request.signatureValid(), "the mock verifier accepts the signature");
        assertEquals(json, request.body());
        assertEquals("application/json", request.contentType());
        assertEquals(json, Files.readString(file));
    }

    @Test
    void theMockDropsUpgradeOffersLikeNode() throws Exception {
        // The JDK client's default (HTTP/2) offers "Upgrade: h2c" on plain http, which Node drops: the regression the
        // reporter's HTTP/1.1 client avoids.
        endpoint = new MockEndpoint(SECRET, () -> 200);
        java.net.http.HttpClient defaultClient = java.net.http.HttpClient.newHttpClient();
        java.net.http.HttpRequest request = java.net.http.HttpRequest.newBuilder(endpoint.uri())
              .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}")).build();
        assertThrows(IOException.class,
              () -> defaultClient.send(request, java.net.http.HttpResponse.BodyHandlers.ofString()));
        assertEquals(1, endpoint.upgradeRequests.get());
    }

    @Test
    void retriesServerErrorsButNotRefusals() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        endpoint = new MockEndpoint(SECRET, () -> (calls.incrementAndGet() < 3) ? 503 : 200);
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), SECRET, null, FAST)) {
            assertEquals(S7ResultReporter.Delivery.POSTED, reporter.submit("{}").get(10, TimeUnit.SECONDS));
        }
        assertEquals(3, endpoint.received.size());
        endpoint.close();

        endpoint = new MockEndpoint(SECRET, () -> 422);
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), SECRET, null, FAST)) {
            assertEquals(S7ResultReporter.Delivery.REFUSED, reporter.submit("{}").get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, endpoint.received.size(), "a refused result is not retried");
    }

    @Test
    void aWrongSecretIsRefusedByTheVerifier() throws Exception {
        endpoint = new MockEndpoint(SECRET, () -> 200);
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), "another-secret", null, FAST)) {
            assertEquals(S7ResultReporter.Delivery.REFUSED, reporter.submit("{}").get(10, TimeUnit.SECONDS));
        }
        assertEquals(1, endpoint.received.size());
    }

    @Test
    void givesUpOnAnUnreachableEndpoint() throws Exception {
        URI nowhere = URI.create("http://127.0.0.1:9/api/gateway/bout-results");
        try (S7ResultReporter reporter = new S7ResultReporter(nowhere, SECRET, null, FAST)) {
            assertEquals(S7ResultReporter.Delivery.GAVE_UP, reporter.submit("{}").get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    void configurationComesFromTheEnvironment() throws Exception {
        Path file = temp.resolve("r.json");
        try (S7ResultReporter none = S7ResultReporter.fromEnvironment(Map.of(), null, file.toFile())) {
            assertEquals(S7ResultReporter.Delivery.NOT_CONFIGURED, none.submit("{}").get(10, TimeUnit.SECONDS));
            assertEquals("{}", Files.readString(file), "the file is written even without an endpoint");
        }
        try (S7ResultReporter unsigned = S7ResultReporter.fromEnvironment(
              Map.of(S7ResultReporter.ENV_URL, "http://127.0.0.1:9/x"), null, null)) {
            assertEquals(S7ResultReporter.Delivery.NOT_CONFIGURED, unsigned.submit("{}").get(10, TimeUnit.SECONDS),
                  "never posts unsigned");
        }
        endpoint = new MockEndpoint(SECRET, () -> 200);
        try (S7ResultReporter reporter = S7ResultReporter.fromEnvironment(
              Map.of(S7ResultReporter.ENV_URL, "http://127.0.0.1:9/ignored", S7ResultReporter.ENV_SECRET, SECRET),
              endpoint.uri().toString(), null)) {
            assertEquals(S7ResultReporter.Delivery.POSTED, reporter.submit("{}").get(10, TimeUnit.SECONDS),
                  "--results-url wins over the environment");
        }
    }

    /**
     * A stand-in for the manager's POST /api/gateway/bout-results: checks the signature (401 when wrong, like the
     * manager) and otherwise answers with the given status. Like Node's HTTP server under Next.js, it drops a request
     * that asks for a protocol upgrade (the JDK client's default "Upgrade: h2c") without answering: found when the
     * first real bout's POST never arrived.
     */
    static final class MockEndpoint implements AutoCloseable {
        record Request(String body, String signature, String contentType, boolean signatureValid) {}

        final List<Request> received = new CopyOnWriteArrayList<>();
        final AtomicInteger upgradeRequests = new AtomicInteger();
        private final HttpServer server;

        MockEndpoint(String secret, IntSupplier status) throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/gateway/bout-results", exchange -> handle(exchange, secret, status));
            server.start();
        }

        private void handle(HttpExchange exchange, String secret, IntSupplier status) throws IOException {
            if (exchange.getRequestHeaders().containsKey("Upgrade")) {
                upgradeRequests.incrementAndGet();
                exchange.close();
                return;
            }
            byte[] body = exchange.getRequestBody().readAllBytes();
            String signature = exchange.getRequestHeaders().getFirst(S7ResultReporter.SIGNATURE_HEADER);
            boolean valid = S7ResultReporter.sign(secret, body).equals(signature);
            received.add(new Request(new String(body, StandardCharsets.UTF_8), signature,
                  exchange.getRequestHeaders().getFirst("Content-Type"), valid));
            int code = valid ? status.getAsInt() : 401;
            byte[] reply = ((code == 200) ? "{\"ok\":true,\"summary\":\"mock\"}" : "{\"error\":\"" + code + "\"}")
                  .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(code, reply.length);
            exchange.getResponseBody().write(reply);
            exchange.close();
        }

        URI uri() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/api/gateway/bout-results");
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
