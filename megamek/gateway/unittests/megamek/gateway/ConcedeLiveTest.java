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

import static megamek.gateway.LiveGameHarness.RED_UNIT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.MMConstants;
import megamek.client.bot.AIType;
import megamek.client.bot.BotClient;
import megamek.client.bot.BotFactory;
import megamek.client.bot.princess.BehaviorSettingsFactory;
import megamek.gateway.LiveGameHarness.Browser;
import megamek.gateway.LiveGameHarness.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A browser seat concedes (protocol 0.7): the engine's forced victory for the other side, after which the seat plays
 * out its own turns, so the game reaches the victory phase with no further orders from the browser, as when the
 * player has gone back to the campaign manager. The opponent is Princess, as in a "human vs Princess" training bout.
 */
class ConcedeLiveTest {

    private LiveGameHarness harness;
    private BotClient princess;

    @AfterEach
    void tearDown() {
        if (princess != null) {
            princess.die();
        }
        if (harness != null) {
            harness.close();
        }
    }

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void aConcedingSeatEndsTheGameAsItsOpponentsVictory() throws Exception {
        harness = new LiveGameHarness(LiveGameHarness.TEST_DUEL, game -> { });

        Browser spectator = harness.browser();
        assertEquals("not-seated", concede(spectator).path("code").asText(), "a spectator can't concede");

        princess = BotFactory.createBot(AIType.PRINCESS, "Blue Team", MMConstants.LOCALHOST_IP,
              harness.server.getPort(), BehaviorSettingsFactory.getInstance().DEFAULT_BEHAVIOR);
        assertTrue(princess.connect(), "Princess connects for Blue");
        long until = System.currentTimeMillis() + 20_000;
        while ((princess.getLocalPlayer() == null) && (System.currentTimeMillis() < until)) {
            Thread.sleep(50);
        }
        assertNotNull(princess.getLocalPlayer());
        princess.sendPlayerInfo();

        Browser browser = harness.browser();
        JsonNode joined = browser.join("Red Team");
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        Player red = new Player(browser, joined.get("playerId").asInt(), RED_UNIT);
        long started = System.currentTimeMillis() + 30_000;
        while ((red.state == null) && (System.currentTimeMillis() < started)) {
            red.pump(100);
        }
        assertNotNull(red.state, "the seat sees the game");

        JsonNode conceded = concede(browser);
        assertEquals("conceded", conceded.path("type").asText(), String.valueOf(conceded));
        assertEquals(red.playerId, conceded.get("playerId").asInt());
        assertTrue(harness.seat(red.playerId).conceded());

        // No more orders from the browser: the seat finishes its own turns until the engine declares the victory.
        JsonNode victory = null;
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(3);
        while ((victory == null) && (System.currentTimeMillis() < deadline)) {
            red.pump(100);
            if ((red.state != null) && "victory".equals(red.state.path("phase").asText())) {
                victory = red.state;
            }
        }
        assertNotNull(victory, "the game reached victory; last phase "
              + ((red.state == null) ? "?" : red.state.path("phase").asText()));
        int blueTeam = princess.getLocalPlayer().getTeam();
        assertEquals(blueTeam, victory.get("victory").get("teamId").asInt(), victory.get("victory").toString());
        assertTrue(harness.server.getGame() instanceof megamek.common.game.Game game && game.isForceVictory(),
              "the engine's forced victory, which the s7 result reports as a surrender");

        assertEquals("game-over", concede(browser).path("code").asText(), "a finished game can't be conceded");
    }

    private static JsonNode concede(Browser browser) throws Exception {
        browser.send("{\"type\":\"concede\"}");
        JsonNode reply = browser.await(f -> "conceded".equals(f.path("type").asText())
              || "error".equals(f.path("type").asText()), 20);
        assertNotNull(reply, "no reply to concede; saw " + browser.types());
        return reply;
    }
}
