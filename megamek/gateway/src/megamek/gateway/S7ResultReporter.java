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

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.InvalidKeyException;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;

/**
 * Delivers a bout's {@code s7.bout-result/3} (or {@code /4}) document: always written to a file (the GM can paste it into the
 * manager), and POSTed to the manager's results endpoint when one is configured. The POST is signed the way the
 * manager verifies it: {@code X-S7-Signature: sha256=<hex HMAC-SHA256 of the raw body>} with the shared secret.
 *
 * <p>Configuration comes from the environment of the server process (the manager's local orchestrator starts it with
 * its own environment): {@value #ENV_URL} (e.g. {@code http://localhost:3000/api/gateway/bout-results}) and
 * {@value #ENV_SECRET}. The secret is never taken from the command line, where other users could read it.</p>
 *
 * <p>Delivery retries network errors and 5xx/408/429 replies with back-off; any other 4xx is the manager refusing the
 * document (bad signature, no running game, a result it rejects) and is final. Runs on its own daemon thread so it
 * never holds up the game.</p>
 */
public final class S7ResultReporter implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(S7ResultReporter.class);

    public static final String ENV_URL = "MEGAMEK_RESULTS_URL";
    public static final String ENV_SECRET = "MEGAMEK_GATEWAY_SECRET";
    public static final String SIGNATURE_HEADER = "X-S7-Signature";

    static final long[] DEFAULT_BACKOFF_MILLIS = { 2_000, 5_000, 15_000, 30_000, 60_000 };

    /** How a delivery ended. */
    public enum Delivery { POSTED, REFUSED, GAVE_UP, NOT_CONFIGURED }

    private final @Nullable URI url;
    private final @Nullable String secret;
    private final @Nullable File file;
    private final long[] backoffMillis;
    // HTTP/1.1: the JDK client otherwise opens plain-http requests with an "Upgrade: h2c" offer, and Node's HTTP
    // server (the manager is a Next.js app) drops upgrade requests it has no handler for, without a response.
    private final HttpClient http = HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(Duration.ofSeconds(10))
          .build();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "S7 result delivery");
        thread.setDaemon(true);
        return thread;
    });

    S7ResultReporter(@Nullable URI url, @Nullable String secret, @Nullable File file, long[] backoffMillis) {
        this.url = url;
        this.secret = ((secret == null) || secret.isEmpty()) ? null : secret;
        this.file = file;
        this.backoffMillis = backoffMillis.clone();
    }

    /**
     * @param urlOverride a --results-url argument, which wins over the environment
     * @param file        where the document is always written
     */
    public static S7ResultReporter fromEnvironment(Map<String, String> env, @Nullable String urlOverride,
          @Nullable File file) {
        String url = (urlOverride != null) ? urlOverride : env.get(ENV_URL);
        URI uri = ((url == null) || url.isBlank()) ? null : URI.create(url.strip());
        S7ResultReporter reporter = new S7ResultReporter(uri, env.get(ENV_SECRET), file, DEFAULT_BACKOFF_MILLIS);
        if ((uri != null) && (reporter.secret == null)) {
            LOGGER.error("{} is set but {} is not: results will not be posted (the manager refuses unsigned ones)",
                  ENV_URL, ENV_SECRET);
        } else if (uri == null) {
            LOGGER.warn("No {}: the bout result will only be written to {}", ENV_URL, file);
        } else {
            LOGGER.info("Bout results go to {} (signed)", uri);
        }
        return reporter;
    }

    /** {@code sha256=<hex HMAC-SHA256(body)>}, the manager's {@code X-S7-Signature} value. */
    public static String sign(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return "sha256=" + HexFormat.of().formatHex(mac.doFinal(body));
        } catch (NoSuchAlgorithmException | InvalidKeyException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    /** Writes the document and (if configured) posts it, in the background. */
    public CompletableFuture<Delivery> submit(String json) {
        return CompletableFuture.supplyAsync(() -> deliver(json), executor);
    }

    private Delivery deliver(String json) {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        if (file != null) {
            try {
                Files.write(file.toPath(), body);
                LOGGER.info("Bout result written to {}", file);
            } catch (IOException e) {
                LOGGER.error(e, "Could not write the bout result to {}", file);
            }
        }
        if ((url == null) || (secret == null)) {
            return Delivery.NOT_CONFIGURED;
        }
        HttpRequest request = HttpRequest.newBuilder(url)
              .timeout(Duration.ofSeconds(30))
              .header("Content-Type", "application/json")
              .header(SIGNATURE_HEADER, sign(secret, body))
              .POST(HttpRequest.BodyPublishers.ofByteArray(body))
              .build();
        for (int attempt = 0; ; attempt++) {
            String failure;
            try {
                HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if ((status >= 200) && (status < 300)) {
                    LOGGER.info("Bout result accepted by {}: {}", url, response.body());
                    return Delivery.POSTED;
                }
                if ((status >= 400) && (status < 500) && (status != 408) && (status != 429)) {
                    LOGGER.error("The manager refused the bout result ({}): {}", status, response.body());
                    return Delivery.REFUSED;
                }
                failure = "HTTP " + status;
            } catch (IOException e) {
                failure = e.toString();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Delivery.GAVE_UP;
            }
            if (attempt >= backoffMillis.length) {
                LOGGER.error("Gave up posting the bout result after {} attempts ({}); it is in {}", attempt + 1,
                      failure, file);
                return Delivery.GAVE_UP;
            }
            LOGGER.warn("Posting the bout result failed ({}); retrying in {} ms", failure, backoffMillis[attempt]);
            try {
                Thread.sleep(backoffMillis[attempt]);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Delivery.GAVE_UP;
            }
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        http.close();
    }
}
