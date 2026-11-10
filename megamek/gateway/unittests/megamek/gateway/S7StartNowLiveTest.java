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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.Player;
import megamek.gateway.LiveGameHarness.Browser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * E4, live: the GM's "Start now". A seated 2v2 (the manager's Sortek fixture) with the five-minute join window, two
 * human seats (Kai, Dex) and Princess on the rest. Kai takes his seat; Dex never comes. Long before the deadline the
 * manager writes {@code s7.seat-start/1}: Princess takes Dex's empty seat at once, Kai's held seat stays his, and the
 * deadline counts as passed. A start for another bout is ignored.
 */
class S7StartNowLiveTest {

    static final String KAI = S7SeatTokensLiveTest.KAI;
    static final String DEX = S7SeatTokensLiveTest.DEX;
    /** The manager's default join window (E4: five minutes). */
    static final int FIVE_MINUTES = 300;

    @TempDir
    Path temp;

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void startNowFillsTheEmptySeatsWithPrincessAndLeavesTheHeldOnesHuman() throws Exception {
        try (S7SeatedBout live = new S7SeatedBout(temp, "s7-live-2v2-sortek", List.of(KAI, DEX), FIVE_MINUTES,
              120_000, 30, game -> { })) {
            S7Seats.Grant kai = live.grant(KAI);
            S7Seats.Grant dex = live.grant(DEX);
            long armed = System.currentTimeMillis();

            // Kai takes his seat from his join link and holds it.
            Browser kaiBrowser = live.seatBrowser();
            kaiBrowser.awaitType("hello", 10);
            JsonNode joined = kaiBrowser.join(KAI, kai.token());
            assertEquals("joined", joined.path("type").asText(), joined.toString());
            new LiveGameHarness.Player(kaiBrowser, kai.playerId(), 101).pump(1500);

            // A "Start now" for some other bout changes nothing.
            Path start = temp.resolve(S7Seats.START_FILE);
            Files.writeString(start, "{\"contract\":\"" + S7Seats.START_CONTRACT + "\",\"boutId\":\"another-bout\","
                  + "\"requestedAt\":\"3067-01-01T00:00:00Z\"}");
            Thread.sleep(2 * S7SeatFallback.START_POLL_MILLIS + 500);
            assertFalse(live.fallback.deadlinePassed(), "a start for another bout is ignored");
            assertEquals(List.of(), live.fallback.takenOver());

            // The GM presses Start now (the manager writes the bout's s7.seat-start/1).
            Files.writeString(start, "{\"contract\":\"" + S7Seats.START_CONTRACT + "\",\"boutId\":\""
                  + live.bout.boutId() + "\",\"requestedAt\":\"3067-01-01T00:00:00Z\"}");
            assertTrue(S7SeatTokensLiveTest.waitFor(() -> live.fallback.takenOver().contains(DEX), 20),
                  "Princess takes the empty seat at once");
            long took = System.currentTimeMillis() - armed;
            assertTrue(took < TimeUnit.SECONDS.toMillis(60), "well before the five-minute deadline: " + took + " ms");
            assertTrue(live.fallback.startedNow());
            assertTrue(live.fallback.deadlinePassed());
            assertTrue(S7SeatTokensLiveTest.waitFor(() -> {
                boolean[] flown = new boolean[1];
                live.server.runUnderServerLock(() ->
                      flown[0] = !live.server.getGame().getPlayer(dex.playerId()).isGhost());
                return flown[0];
            }, 20), "Dex's seat is flown");
            // Kai's held seat stays human: Princess took only the empty one, and Kai still drives his unit.
            assertEquals(List.of(DEX), live.fallback.takenOver());
            assertFalse(live.seats.isPrincessFlown(kai.playerId()), "Kai's seat stays his");
            live.server.runUnderServerLock(() -> assertTrue(live.server.getGame().getPlayersList().stream()
                  .noneMatch(Player::isGhost), "every combatant is flown: the bout is under way"));
            Browser late = live.seatBrowser();
            late.awaitType("hello", 10);
            assertEquals("princess-seat", late.join(DEX, dex.token()).get("code").asText(),
                  "Dex's link no longer opens the seat Princess took");
        }
    }
}
