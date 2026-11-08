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

import static megamek.gateway.LiveGameHarness.BLUE_UNIT;
import static megamek.gateway.LiveGameHarness.RED_UNIT;
import static megamek.gateway.LiveGameHarness.hasUnit;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.options.OptionsConstants;
import megamek.common.planetaryConditions.Light;
import megamek.gateway.LiveGameHarness.Browser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Per-player views: a browser that takes a seat sees what the server shows that player, not the omniscient spectator
 * view. The filtering is the server's own (double-blind here): the seat's client receives the filtered packets, and
 * the gateway builds the view from that client's game.
 */
class PlayerSeatViewTest {

    private LiveGameHarness harness;

    @AfterEach
    void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    @Test
    @Timeout(value = 2, unit = TimeUnit.MINUTES)
    void aSeatedPlayerOnlySeesWhatTheServerShowsThem() throws Exception {
        // Double-blind on a pitch-black night: the two 'Meks in opposite corners cannot see each other.
        harness = new LiveGameHarness(LiveGameHarness.TEST_DUEL, game -> {
            game.getOptions().getOption(OptionsConstants.ADVANCED_DOUBLE_BLIND).setValue(true);
            game.getPlanetaryConditions().setLight(Light.PITCH_BLACK);
        });
        Browser spectator = harness.browser();
        Browser red = harness.browser();
        Browser blue = harness.browser();

        JsonNode redJoined = red.join("Red Team");
        assertEquals("joined", redJoined.get("type").asText(), redJoined.toString());
        JsonNode blueJoined = blue.join("Blue Team");
        assertEquals("joined", blueJoined.get("type").asText(), blueJoined.toString());
        assertEquals(32, redJoined.get("token").asText().length());
        LiveGameHarness.autoAcknowledge(harness.seat(redJoined.get("playerId").asInt()));
        LiveGameHarness.autoAcknowledge(harness.seat(blueJoined.get("playerId").asInt()));

        // Play reaches the movement phase (units are already on the map).
        JsonNode spectatorState = spectator.await(f -> "state".equals(f.path("type").asText())
              && "movement".equals(f.path("phase").asText()), 60);
        assertNotNull(spectatorState, "the spectator never saw the movement phase: " + spectator.types());
        assertTrue(hasUnit(spectatorState, RED_UNIT) && hasUnit(spectatorState, BLUE_UNIT), "spectators see all");

        JsonNode redState = red.await(f -> "state".equals(f.path("type").asText())
              && "movement".equals(f.path("phase").asText()), 30);
        JsonNode blueState = blue.await(f -> "state".equals(f.path("type").asText())
              && "movement".equals(f.path("phase").asText()), 30);
        assertNotNull(redState, "red never saw the movement phase: " + red.types());
        assertNotNull(blueState, "blue never saw the movement phase: " + blue.types());

        assertTrue(hasUnit(redState, RED_UNIT), "red sees its own 'Mek");
        assertFalse(hasUnit(redState, BLUE_UNIT), "red must not see the hidden Marauder: " + redState.get("units"));
        assertTrue(hasUnit(blueState, BLUE_UNIT), "blue sees its own 'Mek");
        assertFalse(hasUnit(blueState, RED_UNIT), "blue must not see the hidden Rifleman: " + blueState.get("units"));

        // Seats report the server's game id, get the map, and see every player and that their seats are taken.
        assertEquals(spectatorState.get("gameId").asText(), redState.get("gameId").asText());
        assertTrue(red.seen.stream().anyMatch(f -> "board".equals(f.path("type").asText())), "seats get the map");
        for (JsonNode player : redState.get("players")) {
            if (player.get("name").asText().endsWith("Team")) {
                assertFalse(player.get("ghost").asBoolean(), player.toString());
            }
        }
    }

    @Test
    @Timeout(value = 2, unit = TimeUnit.MINUTES)
    void seatsCanBeTakenOnlyOnceResumedByTokenAndGivenBack() throws Exception {
        harness = new LiveGameHarness(LiveGameHarness.TEST_DUEL, game -> { });
        Browser first = harness.browser();
        Browser second = harness.browser();

        JsonNode joined = first.join("Red Team");
        assertEquals("joined", joined.get("type").asText(), joined.toString());
        JsonNode refused = second.join("Red Team");
        assertEquals("seat-taken", refused.get("code").asText(), refused.toString());
        JsonNode unknown = second.join("Green Team");
        assertEquals("no-such-seat", unknown.get("code").asText(), unknown.toString());

        // A reload: the first browser goes away, a new connection resumes the seat with its token.
        first.close();
        Browser reloaded = harness.browser();
        reloaded.send("{\"type\":\"resume\",\"token\":\"" + joined.get("token").asText() + "\"}");
        JsonNode resumed = reloaded.awaitType("joined", 10);
        assertEquals(joined.get("playerId").asInt(), resumed.get("playerId").asInt());
        reloaded.awaitType("state", 10);

        reloaded.send("{\"type\":\"resume\",\"token\":\"nope\"}");
        assertEquals("bad-token", reloaded.awaitType("error", 10).get("code").asText());

        // Giving the seat back makes it a ghost again, so it can be taken anew.
        reloaded.send("{\"type\":\"leave\"}");
        reloaded.awaitType("left", 10);
        JsonNode again = null;
        for (int attempt = 0; attempt < 50 && (again == null || !"joined".equals(again.path("type").asText()));
              attempt++) {
            Thread.sleep(100);
            again = second.join("Red Team");
        }
        assertEquals("joined", again.get("type").asText(), String.valueOf(again));
    }
}
