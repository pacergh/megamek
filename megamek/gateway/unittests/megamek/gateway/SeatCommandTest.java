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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.ManeuverType;
import megamek.common.board.Coords;
import megamek.common.enums.MoveStepType;
import megamek.common.moves.MovePath;
import megamek.common.units.Entity;
import megamek.gateway.LiveGameHarness.Browser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The command path: browsers play a turn through the gateway, and the engine (the real server) decides. Commands become
 * the same packets a Java client sends; an illegal command is sent anyway and refused or clipped by the server.
 */
class SeatCommandTest {

    static final File CLOSE_DUEL = new File("gateway/scenarios/GatewayTestCloseDuel.mms");

    private LiveGameHarness harness;

    @AfterEach
    void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    /** A seated browser and the latest state it saw. */
    private static final class Player {
        final Browser browser;
        final int playerId;
        final int unitId;
        JsonNode state;
        final Set<String> acknowledged = new HashSet<>();
        int requests;

        Player(Browser browser, int playerId, int unitId) {
            this.browser = browser;
            this.playerId = playerId;
            this.unitId = unitId;
        }

        String nextId() {
            return "r" + (++requests);
        }

        boolean myTurn(String phase) {
            return (state != null) && phase.equals(state.path("phase").asText())
                  && (state.path("activePlayerId").asInt(-1) == playerId);
        }

        /** Sends a request and waits for its reply (any other frames are kept as state updates). */
        JsonNode request(String json) throws Exception {
            String id = nextId();
            browser.send(json.replaceFirst("\\{", "{\"requestId\":\"" + id + "\","));
            JsonNode reply = browser.await(f -> {
                if ("state".equals(f.path("type").asText())) {
                    state = f;
                }
                return id.equals(f.path("requestId").asText());
            }, 30);
            assertNotNull(reply, "no reply to " + json + "; saw " + browser.types());
            return reply;
        }

        /** Reads frames for up to {@code millis}, keeping the newest state. */
        void pump(long millis) throws InterruptedException {
            long until = System.currentTimeMillis() + millis;
            while (System.currentTimeMillis() < until) {
                JsonNode f = browser.frames.poll(50, TimeUnit.MILLISECONDS);
                if (f != null) {
                    browser.seen.add(f);
                    if ("state".equals(f.path("type").asText())) {
                        state = f;
                    }
                }
            }
        }

        /** Acknowledges a non-turn phase once, through the gateway's done command. */
        void acknowledgeIfNeeded() throws Exception {
            if (state == null) {
                return;
            }
            String phase = state.path("phase").asText();
            String key = state.path("round").asInt() + ":" + phase;
            if (!isTurnPhase(phase) && !"lounge".equals(phase) && acknowledged.add(key)) {
                JsonNode ack = request("{\"type\":\"done\"}");
                assertTrue(ack.get("sent").asBoolean(), ack.toString());
            }
        }
    }

    static boolean isTurnPhase(String phase) {
        return List.of("deployment", "movement", "firing", "physical", "targeting", "offboard", "pre_firing",
              "premovement").contains(phase);
    }

    private static JsonNode unit(JsonNode state, int id) {
        for (JsonNode unit : state.get("units")) {
            if (unit.get("id").asInt() == id) {
                return unit;
            }
        }
        return null;
    }

    private Player seat(String name, int unitId) throws Exception {
        Browser browser = harness.browser();
        JsonNode joined = browser.join(name);
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        return new Player(browser, joined.get("playerId").asInt(), unitId);
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void browsersPlayARoundAndTheEngineAppliesItLikeAJavaClientsTurn() throws Exception {
        harness = new LiveGameHarness(CLOSE_DUEL, game -> { });
        Browser spectator = harness.browser();
        Player red = seat("Red Team", RED_UNIT);
        Player blue = seat("Blue Team", BLUE_UNIT);
        List<Player> players = List.of(red, blue);

        Map<Integer, JsonNode> plannedMoves = new HashMap<>();
        Map<Integer, List<String>> declaredWeapons = new HashMap<>();
        Set<Integer> physicalDone = new HashSet<>();
        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(2);
        JsonNode spectatorState = null;
        while (System.currentTimeMillis() < deadline) {
            for (Player p : players) {
                p.pump(100);
                p.acknowledgeIfNeeded();
                if (p.myTurn("movement") && !plannedMoves.containsKey(p.unitId)) {
                    plannedMoves.put(p.unitId, moveOneUnit(p));
                } else if (p.myTurn("firing") && !declaredWeapons.containsKey(p.unitId)) {
                    declaredWeapons.put(p.unitId, fireEverything(p, (p == red) ? BLUE_UNIT : RED_UNIT));
                } else if (p.myTurn("physical") && physicalDone.add(p.unitId)) {
                    // No physical attack: an empty attack declaration ends the unit's physical turn.
                    JsonNode ack = p.request("{\"type\":\"fire\",\"unitId\":" + p.unitId + ",\"weaponIds\":[]}");
                    assertTrue(ack.get("sent").asBoolean(), ack.toString());
                }
            }
            JsonNode f;
            while ((f = spectator.frames.poll()) != null) {
                if ("state".equals(f.path("type").asText())) {
                    spectatorState = f;
                    spectator.seen.add(f);
                }
            }
            if ((spectatorState != null) && "end_report".equals(spectatorState.path("phase").asText())
                  && (declaredWeapons.size() == 2)) {
                break;
            }
        }
        assertEquals(2, plannedMoves.size(), "both players moved: " + plannedMoves.keySet());

        // The engine applied each move exactly as planned (position, facing, movement type), as for a Java client.
        // (Scenario games number their first round 0. This game has no movement report phase; the first state after
        // movement is offboard / pre-firing / firing.)
        int firstRound = spectator.seen.stream().filter(s -> "movement".equals(s.path("phase").asText()))
              .mapToInt(s -> s.get("round").asInt()).findFirst().orElse(-1);
        JsonNode endOfMovement = spectator.seen.stream()
              .filter(s -> List.of("movement_report", "offboard", "pre_firing", "firing")
                    .contains(s.path("phase").asText()) && s.get("round").asInt() == firstRound)
              .findFirst().orElse(null);
        assertNotNull(endOfMovement, "no state after movement in round " + firstRound + ": phases "
              + spectator.seen.stream().map(s -> s.path("phase").asText()).distinct().toList());
        for (Map.Entry<Integer, JsonNode> move : plannedMoves.entrySet()) {
            JsonNode plan = move.getValue();
            JsonNode unit = unit(endOfMovement, move.getKey());
            assertEquals(plan.get("end"), unit.get("pos"), "unit " + move.getKey() + " ends where planned");
            assertEquals(plan.get("facing").asInt(), unit.get("facing").asInt(), "facing as planned");
        }

        // The firing declarations were resolved by the engine: every declared weapon appears in the round's attacks.
        assertEquals(2, declaredWeapons.size(), "both players fired: " + declaredWeapons.keySet());
        JsonNode endOfFiring = spectator.seen.stream()
              .filter(s -> "firing_report".equals(s.path("phase").asText()) && s.get("round").asInt() == firstRound)
              .reduce((a, b) -> b).orElse(null);
        assertNotNull(endOfFiring, "no firing report in round " + firstRound);
        for (Map.Entry<Integer, List<String>> declared : declaredWeapons.entrySet()) {
            List<String> resolved = new ArrayList<>();
            for (JsonNode attack : endOfFiring.get("attacks")) {
                if (attack.get("attackerId").asInt() == declared.getKey()) {
                    resolved.add(attack.get("weapon").asText());
                }
            }
            List<String> expected = new ArrayList<>(declared.getValue());
            expected.sort(null);
            resolved.sort(null);
            assertEquals(expected, resolved, "unit " + declared.getKey() + " fired what it declared");
        }
    }

    /** Envelope, plan, then move one hex-ish ahead; returns the plan. Also checks the plan against the engine. */
    private JsonNode moveOneUnit(Player p) throws Exception {
        JsonNode envelope = p.request("{\"type\":\"moveOptions\",\"unitId\":" + p.unitId + ",\"gear\":\"walk\"}");
        assertEquals("moveEnvelope", envelope.get("type").asText(), envelope.toString());
        assertTrue(envelope.get("hexes").size() > 3, "a 'Mek on open ground can go somewhere: " + envelope);
        JsonNode me = unit(p.state, p.unitId);
        JsonNode target = null;
        for (JsonNode hex : envelope.get("hexes")) {
            if ("walk".equals(hex.get("moveType").asText()) && (hex.get("mp").asInt() == 2)) {
                target = hex;
                break;
            }
        }
        assertNotNull(target, "a hex two walking MP away: " + envelope);
        int facing = (me.get("facing").asInt() + 1) % 6;
        String to = "{\"x\":" + target.get("x").asInt() + ",\"y\":" + target.get("y").asInt() + "}";
        JsonNode plan = p.request("{\"type\":\"planMove\",\"unitId\":" + p.unitId + ",\"to\":" + to + ",\"facing\":"
              + facing + ",\"gear\":\"walk\"}");
        assertEquals("movePlan", plan.get("type").asText(), plan.toString());
        assertTrue(plan.get("legal").asBoolean(), plan.toString());
        assertEquals(facing, plan.get("facing").asInt());
        assertEquals(target.get("x").asInt(), plan.get("end").get("x").asInt());

        // The same path built directly with the engine API the Java client's movement display uses.
        Seat seat = harness.seat(p.playerId);
        MovePath[] javaPath = new MovePath[1];
        Coords dest = new Coords(target.get("x").asInt(), target.get("y").asInt());
        Seat.onClientThread(() -> {
            Entity entity = seat.client().getGame().getEntity(p.unitId);
            MovePath path = new MovePath(seat.client().getGame(), entity);
            path.findPathTo(dest, MoveStepType.FORWARDS);
            path.rotatePathfinder(facing, false, ManeuverType.MAN_NONE);
            javaPath[0] = path;
        });
        assertEquals(javaPath[0].getFinalCoords().getX(), plan.get("end").get("x").asInt());
        assertEquals(javaPath[0].getFinalCoords().getY(), plan.get("end").get("y").asInt());
        assertEquals(javaPath[0].getMpUsed(), plan.get("mpUsed").asInt());
        assertEquals(javaPath[0].length(), plan.get("steps").size());

        JsonNode ack = p.request("{\"type\":\"move\",\"unitId\":" + p.unitId + ",\"to\":" + to + ",\"facing\":"
              + facing + ",\"gear\":\"walk\"}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        return plan;
    }

    private List<String> fireEverything(Player p, int targetId) throws Exception {
        JsonNode plan = p.request("{\"type\":\"planAttack\",\"unitId\":" + p.unitId + ",\"targetId\":" + targetId + "}");
        assertEquals("attackPlan", plan.get("type").asText(), plan.toString());
        assertTrue(plan.get("range").asInt() > 0, plan.toString());
        List<Integer> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (JsonNode weapon : plan.get("weapons")) {
            if (weapon.get("canFire").asBoolean() && !weapon.get("toHit").isNull()) {
                ids.add(weapon.get("weaponId").asInt());
                names.add(weapon.get("name").asText());
            }
        }
        assertFalse(ids.isEmpty(), "at this range some weapon has a to-hit number: " + plan);
        JsonNode ack = p.request("{\"type\":\"fire\",\"unitId\":" + p.unitId + ",\"targetId\":" + targetId
              + ",\"weaponIds\":" + ids + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        return names;
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void illegalCommandsAreRefusedByTheEngineNotTheGateway() throws Exception {
        harness = new LiveGameHarness(CLOSE_DUEL, game -> { });
        Browser spectator = harness.browser();
        Player red = seat("Red Team", RED_UNIT);
        Player blue = seat("Blue Team", BLUE_UNIT);

        // Spectators cannot command; unknown units and malformed requests never reach the engine.
        spectator.send("{\"type\":\"move\",\"unitId\":101}");
        assertEquals("read-only", spectator.awaitType("error", 10).get("code").asText());
        JsonNode unknown = red.request("{\"type\":\"move\",\"unitId\":999}");
        assertFalse(unknown.get("sent").asBoolean());
        assertEquals("no-such-unit", unknown.get("code").asText());
        JsonNode malformed = red.request("{\"type\":\"move\",\"unitId\":101,\"teleport\":true}");
        assertEquals("bad-request", malformed.get("code").asText(), malformed.toString());

        long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(2);
        Player mover = null;
        while ((mover == null) && (System.currentTimeMillis() < deadline)) {
            for (Player p : List.of(red, blue)) {
                p.pump(100);
                p.acknowledgeIfNeeded();
                if (p.myTurn("movement")) {
                    mover = p;
                }
            }
        }
        assertNotNull(mover, "nobody got a movement turn");
        Player waiting = (mover == red) ? blue : red;
        int enemyUnit = waiting.unitId;
        JsonNode enemyBefore = unit(mover.state, enemyUnit);
        JsonNode mineBefore = unit(waiting.state, waiting.unitId);

        // 1. Moving the enemy's unit: the gateway forwards it, the server refuses it (not that player's unit).
        JsonNode ack = mover.request("{\"type\":\"move\",\"unitId\":" + enemyUnit + ",\"to\":{\"x\":14,\"y\":11}}");
        assertTrue(ack.get("sent").asBoolean(), "the gateway does not judge; it forwards: " + ack);
        // 2. Moving out of turn: also forwarded, also refused.
        JsonNode outOfTurn = waiting.request("{\"type\":\"move\",\"unitId\":" + waiting.unitId
              + ",\"to\":{\"x\":13,\"y\":11}}");
        assertTrue(outOfTurn.get("sent").asBoolean());
        mover.pump(1500);
        waiting.pump(200);
        assertEquals(enemyBefore.get("pos"), unit(mover.state, enemyUnit).get("pos"), "enemy unit not moved");
        assertEquals(mineBefore.get("pos"), unit(waiting.state, waiting.unitId).get("pos"), "out-of-turn move refused");
        assertTrue(mover.myTurn("movement"), "still the mover's turn after the refused commands");

        // 3. A path far longer than the unit's MP: planned as illegal, sent anyway, clipped by the server where it
        // becomes illegal - the unit ends on the last legal hex, not at the destination.
        String far = "{\"x\":0,\"y\":16}";
        JsonNode plan = mover.request("{\"type\":\"planMove\",\"unitId\":" + mover.unitId + ",\"to\":" + far
              + ",\"gear\":\"walk\"}");
        assertFalse(plan.get("legal").asBoolean(), "too far to walk or run: " + plan);
        JsonNode lastLegal = null;
        for (JsonNode step : plan.get("steps")) {
            if (step.get("legal").asBoolean()) {
                lastLegal = step;
            }
        }
        assertNotNull(lastLegal);
        JsonNode sent = mover.request("{\"type\":\"move\",\"unitId\":" + mover.unitId + ",\"to\":" + far
              + ",\"gear\":\"walk\"}");
        assertTrue(sent.get("sent").asBoolean());
        JsonNode moved = null;
        long until = System.currentTimeMillis() + 20_000;
        while ((moved == null) && (System.currentTimeMillis() < until)) {
            mover.pump(200);
            JsonNode u = unit(mover.state, mover.unitId);
            if (!u.get("pos").equals(unit(spectatorLess(mover), mover.unitId).get("pos")) || u.get("done").asBoolean()) {
                moved = u;
            }
        }
        assertNotNull(moved, "the clipped move was applied");
        assertEquals(lastLegal.get("x").asInt(), moved.get("pos").get("x").asInt(), "stopped at the last legal step");
        assertEquals(lastLegal.get("y").asInt(), moved.get("pos").get("y").asInt(), "stopped at the last legal step");
        assertTrue(moved.get("done").asBoolean());
    }

    /** The mover's state before any of this test's moves: the first movement-phase state it saw. */
    private static JsonNode spectatorLess(Player p) {
        return p.browser.seen.stream().filter(f -> "state".equals(f.path("type").asText())
              && "movement".equals(f.path("phase").asText())).findFirst().orElseThrow();
    }
}
