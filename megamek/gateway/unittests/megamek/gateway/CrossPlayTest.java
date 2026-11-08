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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.MMConstants;
import megamek.client.bot.AIType;
import megamek.client.bot.BotClient;
import megamek.client.bot.BotFactory;
import megamek.client.bot.princess.BehaviorSettingsFactory;
import megamek.common.board.Coords;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Entity;
import megamek.gateway.LiveGameHarness.Browser;
import megamek.gateway.LiveGameHarness.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Cross-play: one seat played from a browser through the gateway, the other by a Java client connected to the same
 * server over TCP by player name (the path a MegaMek GUI client takes; here a Princess {@link BotClient}, which is a
 * {@code megamek.client.Client} sending the same packets). They play the close duel to the end.
 *
 * <p>The browser plays with the commands its Orders UI sends: envelope then move towards the enemy facing it, fire
 * every weapon that has a to-hit number, the likeliest physical attack, Done in report phases.</p>
 */
class CrossPlayTest {

    /** Rounds after which a stalemate is ended with /victory. */
    static final int STALEMATE_ROUNDS = 20;

    private LiveGameHarness harness;
    private BotClient javaClient;

    @AfterEach
    void tearDown() {
        if (javaClient != null) {
            javaClient.die();
        }
        if (harness != null) {
            harness.close();
        }
    }

    @Test
    @Timeout(value = 9, unit = TimeUnit.MINUTES)
    void aBrowserAndAJavaClientPlayAGameToTheEnd() throws Exception {
        harness = new LiveGameHarness(SeatCommandTest.CLOSE_DUEL, game ->
              // An ejected pilot alone would keep its side in the game while Princess ignores it; let crews flee.
              game.getOptions().getOption(OptionsConstants.ADVANCED_GROUND_MOVEMENT_EJECTED_PILOTS_FLEE).setValue(true));
        Browser spectator = harness.browser();

        // The Java client takes Blue's seat by name, exactly as a Java player connecting to this server would.
        javaClient = BotFactory.createBot(AIType.PRINCESS, "Blue Team", MMConstants.LOCALHOST_IP,
              harness.server.getPort(), BehaviorSettingsFactory.getInstance().DEFAULT_BEHAVIOR);
        assertTrue(javaClient.connect(), "the Java client connects");
        long until = System.currentTimeMillis() + 20_000;
        while ((javaClient.getLocalPlayer() == null) && (System.currentTimeMillis() < until)) {
            Thread.sleep(50);
        }
        assertNotNull(javaClient.getLocalPlayer());
        assertEquals("Blue Team", javaClient.getLocalPlayer().getName(), "it got Blue's seat, not a new player");
        javaClient.sendPlayerInfo();

        Browser browser = harness.browser();
        JsonNode joined = browser.join("Red Team");
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        Player red = new Player(browser, joined.get("playerId").asInt(), RED_UNIT);

        int browserOrders = 0;
        Set<String> javaPositions = new HashSet<>();
        Set<String> browserSeenJavaPositions = new HashSet<>();
        JsonNode victory = null;
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(8);
        int lastRound = -1;
        boolean victoryRequested = false;
        java.util.Map<String, Integer> phasesSeen = new java.util.TreeMap<>();
        while ((victory == null) && (System.currentTimeMillis() < deadline)) {
            red.pump(100);
            red.acknowledgeIfNeeded();
            if (red.state != null) {
                lastRound = red.state.get("round").asInt();
                // Two crippled 'Meks can stalemate (seen: 75 rounds). As the looping bot server does, end such a
                // game with the engine's own /victory command, sent by the Java client like any player could.
                if ((lastRound >= STALEMATE_ROUNDS) && !victoryRequested) {
                    javaClient.sendChat("/victory");
                    victoryRequested = true;
                }
                JsonNode marauder = unit(red.state, BLUE_UNIT);
                if ((marauder != null) && !marauder.get("pos").isNull()) {
                    browserSeenJavaPositions.add(marauder.get("pos").toString() + marauder.get("facing"));
                }
                if ("victory".equals(red.state.path("phase").asText())) {
                    victory = red.state;
                }
            }
            if (red.myTurn("movement")) {
                browserOrders += moveTowards(red);
            } else if (red.myTurn("firing")) {
                browserOrders += fireAll(red);
            } else if (red.myTurn("physical")) {
                browserOrders += physical(red);
            } else if ((red.state != null) && LiveGameHarness.isTurnPhaseName(red.state.path("phase").asText())
                  && (red.state.path("activePlayerId").asInt(-1) == red.playerId)) {
                JsonNode ack = red.request("{\"type\":\"pass\",\"unitId\":" + RED_UNIT + "}");
                assertTrue(ack.get("sent").asBoolean(), ack.toString());
                browserOrders++;
            }
            // What the Java client's own game shows about the Marauder it is playing.
            Entity javaUnit = javaClient.getGame().getEntity(BLUE_UNIT);
            if ((javaUnit != null) && (javaUnit.getPosition() != null)) {
                javaPositions.add(javaUnit.getPosition().toString() + javaUnit.getFacing());
            }
        }
        assertNotNull(victory, "the game reached victory; last round " + lastRound + ", browser orders "
              + browserOrders);
        // A record of the game for the milestone report: build/crossplay-summary.txt.
        StringBuilder summary = new StringBuilder();
        summary.append("rounds: ").append(lastRound).append('\n')
              .append("browser orders sent: ").append(browserOrders).append('\n')
              .append("Java client positions seen by the browser: ").append(browserSeenJavaPositions.size()).append('\n')
              .append("victory: ").append(victory.get("victory"))
              .append(victoryRequested ? " (stalemate: /victory after " + STALEMATE_ROUNDS + " rounds)" : " (by combat)")
              .append('\n')
              .append("units at the end: ").append(victory.get("units").toString().replaceAll("\\{\"id\"", "\n  {\"id\""))
              .append('\n');
        java.nio.file.Files.writeString(java.nio.file.Path.of("build", "crossplay-summary.txt"), summary.toString());
        assertTrue(browserOrders >= 6, "the browser played several turns: " + browserOrders);
        assertTrue(browserSeenJavaPositions.size() > 1, "the browser saw the Java client's 'Mek move: "
              + browserSeenJavaPositions);
        assertTrue(javaPositions.size() > 1, "the Java client's own game followed its moves");
        // Both clients saw the same game end; the spectator feed agrees.
        JsonNode spectatorVictory = spectator.await(f -> "state".equals(f.path("type").asText())
              && "victory".equals(f.path("phase").asText()), 30);
        assertNotNull(spectatorVictory);
        // Same result in every view. (Winner names can differ: a client-side game drops a player who disconnected at
        // the end - Princess does - before the server's game does, so compare the ids.)
        for (String field : List.of("draw", "playerId", "teamId")) {
            assertEquals(spectatorVictory.get("victory").get(field), victory.get("victory").get(field),
                  "same " + field + " in every view");
        }
        JsonNode result = victory.get("victory");
        assertTrue(result.get("draw").asBoolean() || !result.get("teamId").isNull() || !result.get("playerId").isNull(),
              "a winner or a draw: " + result);
    }

    private static JsonNode unit(JsonNode state, int id) {
        for (JsonNode u : state.get("units")) {
            if (u.get("id").asInt() == id) {
                return u;
            }
        }
        return null;
    }

    private static Coords coords(JsonNode pos) {
        return new Coords(pos.get("x").asInt(), pos.get("y").asInt());
    }

    /** Envelope, then the reachable hex nearest the enemy, facing it (stand still if the enemy is hidden or gone). */
    private static int moveTowards(Player p) throws Exception {
        JsonNode me = unit(p.state, p.unitId);
        JsonNode enemy = unit(p.state, BLUE_UNIT);
        if ((enemy == null) || enemy.get("pos").isNull() || (me == null) || me.get("pos").isNull()) {
            return sent(p.request("{\"type\":\"move\",\"unitId\":" + p.unitId + "}"));
        }
        Coords target = coords(enemy.get("pos"));
        JsonNode envelope = p.request("{\"type\":\"moveOptions\",\"unitId\":" + p.unitId + ",\"gear\":\"walk\"}");
        JsonNode best = null;
        int bestDistance = coords(me.get("pos")).distance(target);
        for (JsonNode hex : envelope.path("hexes")) {
            Coords c = new Coords(hex.get("x").asInt(), hex.get("y").asInt());
            int d = c.distance(target);
            if ((d >= 1) && (d < bestDistance)) {
                best = hex;
                bestDistance = d;
            }
        }
        if (best == null) {
            // Already as close as it gets: just turn to face the enemy.
            int facing = coords(me.get("pos")).direction(target);
            return sent(p.request("{\"type\":\"move\",\"unitId\":" + p.unitId + ",\"facing\":" + facing + "}"));
        }
        Coords to = new Coords(best.get("x").asInt(), best.get("y").asInt());
        int facing = to.direction(target);
        String where = "{\"x\":" + to.getX() + ",\"y\":" + to.getY() + "}";
        JsonNode plan = p.request("{\"type\":\"planMove\",\"unitId\":" + p.unitId + ",\"to\":" + where + ",\"facing\":"
              + facing + ",\"gear\":\"walk\"}");
        String request = plan.path("legal").asBoolean()
              ? "{\"type\":\"move\",\"unitId\":" + p.unitId + ",\"to\":" + where + ",\"facing\":" + facing
                    + ",\"gear\":\"walk\"}"
              : "{\"type\":\"move\",\"unitId\":" + p.unitId + ",\"to\":" + where + ",\"gear\":\"walk\"}";
        return sent(p.request(request));
    }

    private static int fireAll(Player p) throws Exception {
        JsonNode enemy = unit(p.state, BLUE_UNIT);
        if ((enemy == null) || enemy.get("pos").isNull() || enemy.get("destroyed").asBoolean()) {
            return sent(p.request("{\"type\":\"fire\",\"unitId\":" + p.unitId + ",\"weaponIds\":[]}"));
        }
        JsonNode plan = p.request("{\"type\":\"planAttack\",\"unitId\":" + p.unitId + ",\"targetId\":" + BLUE_UNIT + "}");
        List<Integer> ids = new ArrayList<>();
        for (JsonNode w : plan.path("weapons")) {
            if (w.get("canFire").asBoolean() && !w.get("toHit").isNull()) {
                ids.add(w.get("weaponId").asInt());
            }
        }
        return sent(p.request("{\"type\":\"fire\",\"unitId\":" + p.unitId + ",\"targetId\":" + BLUE_UNIT
              + ",\"weaponIds\":" + ids + "}"));
    }

    private static int physical(Player p) throws Exception {
        JsonNode enemy = unit(p.state, BLUE_UNIT);
        if ((enemy != null) && !enemy.get("pos").isNull()) {
            JsonNode plan = p.request("{\"type\":\"planPhysical\",\"unitId\":" + p.unitId + ",\"targetId\":" + BLUE_UNIT
                  + "}");
            JsonNode best = null;
            for (JsonNode o : plan.path("options")) {
                if (!o.get("toHit").isNull() && ((best == null) || (o.get("toHit").asInt() < best.get("toHit").asInt()))) {
                    best = o;
                }
            }
            if (best != null) {
                return sent(p.request("{\"type\":\"physical\",\"unitId\":" + p.unitId + ",\"targetId\":" + BLUE_UNIT
                      + ",\"attack\":\"" + best.get("attack").asText() + "\"}"));
            }
        }
        return sent(p.request("{\"type\":\"pass\",\"unitId\":" + p.unitId + "}"));
    }

    private static int sent(JsonNode ack) {
        assertTrue(ack.path("sent").asBoolean(), ack.toString());
        return 1;
    }
}
