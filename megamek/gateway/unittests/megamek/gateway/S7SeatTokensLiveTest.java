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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.Player;
import megamek.gateway.LiveGameHarness.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * P1, live: a 2v2 campaign bout (the manager's Sortek fixture) with two human seats, Kai (side A) and Dex (side B);
 * Princess flies Mara and Ivo from the start. A seat token opens only its own seat and drives only its own unit; the
 * spectator token watches and is refused every command; a browser with neither sees nothing; the seat nobody claimed
 * goes to Princess at the join deadline, and so does a seat its player gives back after it.
 */
class S7SeatTokensLiveTest {

    static final String KAI = "Blackhearts: Kai Vance";
    static final String MARA = "Blackhearts: Mara Quist";
    static final String DEX = "Starlight Racers: Dex Orlov";
    static final int DEADLINE_SECONDS = 20;

    @TempDir
    Path temp;

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void aBoutsSeatsOpenOnlyWithTheirTokens() throws Exception {
        try (S7SeatedBout live = new S7SeatedBout(temp, "s7-live-2v2-sortek", List.of(KAI, DEX), DEADLINE_SECONDS,
              1_000, 30, game -> { })) {
            S7Seats.Grant kai = live.grant(KAI);
            S7Seats.Grant dex = live.grant(DEX);
            assertEquals(2, live.grants.seats().size());

            // Princess took Mara and Ivo at once; Kai and Dex wait for their people.
            live.server.runUnderServerLock(() -> {
                assertTrue(live.server.getGame().getPlayer(kai.playerId()).isGhost());
                assertTrue(live.server.getGame().getPlayer(dex.playerId()).isGhost());
            });
            assertTrue(waitFor(() -> {
                boolean[] played = new boolean[1];
                live.server.runUnderServerLock(() -> played[0] = live.server.getGame().getPlayersList().stream()
                      .filter(p -> p.getName().equals(MARA)).noneMatch(Player::isGhost));
                return played[0];
            }, 20), "Princess flies Mara");

            // A browser with neither link: no feed, and no seat without a token.
            Browser stranger = live.stranger();
            JsonNode hello = stranger.awaitType("hello", 10);
            assertFalse(hello.get("spectators").asBoolean(), hello.toString());
            assertTrue(hello.get("seatTokens").asBoolean());
            assertTrue(hello.get("watchToken").asBoolean());
            assertEquals("none", hello.get("role").asText());
            assertNull(stranger.await(f -> List.of("state", "board").contains(f.path("type").asText()), 2),
                  "no omniscient frames without the watch link");
            assertEquals("seat-token-needed", stranger.join(KAI).get("code").asText());
            assertEquals("bad-seat-token", stranger.join(KAI, dex.token()).get("code").asText());
            assertEquals("bad-seat-token", stranger.join(KAI, live.grants.spectatorToken()).get("code").asText());
            assertEquals("princess-seat", stranger.join(MARA, kai.token()).get("code").asText());

            // /state too.
            HttpClient http = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + live.gateway.port() + "/state";
            String closed = http.send(HttpRequest.newBuilder(URI.create(base)).build(),
                  HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(closed.contains("no-state"), closed);
            String open = http.send(HttpRequest.newBuilder(URI.create(base + "?watch=" + live.grants.spectatorToken()))
                  .build(), HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(open.contains("\"type\":\"state\""), open.substring(0, Math.min(200, open.length())));

            // Kai's join link: Kai's seat, and only Kai's unit.
            Browser kaiBrowser = live.seatBrowser();
            kaiBrowser.awaitType("hello", 10);
            JsonNode joined = kaiBrowser.join(KAI, kai.token());
            assertEquals("joined", joined.path("type").asText(), joined.toString());
            assertEquals(kai.playerId(), joined.get("playerId").asInt());
            LiveGameHarness.Player kaiSeat = new LiveGameHarness.Player(kaiBrowser, kai.playerId(), 101);
            kaiSeat.pump(1500);
            for (int other : List.of(201, 102)) {
                JsonNode refused = kaiSeat.request("{\"type\":\"pass\",\"unitId\":" + other + "}");
                assertFalse(refused.get("sent").asBoolean(), refused.toString());
                assertEquals("not-your-unit", refused.get("code").asText(), refused.toString());
            }
            JsonNode mine = kaiSeat.request("{\"type\":\"deployOptions\",\"unitId\":101}");
            assertFalse("not-your-unit".equals(mine.path("code").asText()), mine.toString());

            // The same link reopens the seat from a second tab or device while it is held.
            Browser kaiTablet = live.seatBrowser();
            kaiTablet.awaitType("hello", 10);
            JsonNode again = kaiTablet.join(KAI, kai.token());
            assertEquals("joined", again.path("type").asText(), again.toString());
            assertEquals(kai.playerId(), again.get("playerId").asInt());
            kaiTablet.close();

            // The watch link: the omniscient view, read-only.
            Browser watcher = live.watcher();
            JsonNode watchHello = watcher.awaitType("hello", 10);
            assertTrue(watchHello.get("spectators").asBoolean(), watchHello.toString());
            assertEquals("spectator", watchHello.get("role").asText());
            JsonNode state = watcher.awaitType("state", 15);
            assertEquals(4, state.get("units").size(), "the watcher sees every combatant");
            for (String command : List.of("{\"type\":\"done\",\"requestId\":\"w1\"}",
                  "{\"type\":\"pass\",\"unitId\":101,\"requestId\":\"w2\"}",
                  "{\"type\":\"move\",\"unitId\":201,\"requestId\":\"w3\"}")) {
                watcher.send(command);
                JsonNode error = watcher.await(f -> "error".equals(f.path("type").asText()), 10);
                assertNotNull(error, command);
                assertEquals("read-only", error.get("code").asText(), command);
            }

            // Nobody took Dex's seat: at the deadline Princess flies it, and the link is closed for good.
            assertFalse(live.fallback.deadlinePassed());
            assertTrue(waitFor(() -> live.fallback.takenOver().contains(DEX), DEADLINE_SECONDS + 30),
                  "Princess takes the unclaimed seat at the deadline");
            assertTrue(waitFor(() -> {
                boolean[] played = new boolean[1];
                live.server.runUnderServerLock(() ->
                      played[0] = !live.server.getGame().getPlayer(dex.playerId()).isGhost());
                return played[0];
            }, 20), "Dex is flown");
            assertEquals(List.of(DEX), live.fallback.takenOver(), "Kai's seat stays Kai's");
            Browser late = live.seatBrowser();
            late.awaitType("hello", 10);
            assertEquals("princess-seat", late.join(DEX, dex.token()).get("code").asText());

            // After the deadline, a seat given back goes to Princess too: the bout never waits on a human.
            kaiBrowser.send("{\"type\":\"leave\"}");
            kaiBrowser.awaitType("left", 10);
            assertTrue(waitFor(() -> live.fallback.takenOver().contains(KAI), 30), "Princess takes the left seat");
            live.server.runUnderServerLock(() -> assertTrue(live.server.getGame().getPlayersList().stream()
                  .noneMatch(Player::isGhost), "every combatant is flown"));
        }
    }

    static boolean waitFor(BooleanSupplier condition, int seconds) throws InterruptedException {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(seconds);
        while (System.currentTimeMillis() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(200);
        }
        return condition.getAsBoolean();
    }
}
