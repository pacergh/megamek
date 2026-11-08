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
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.enums.MoveStepType;
import megamek.common.moves.MovePath;
import megamek.common.units.Entity;
import megamek.gateway.LiveGameHarness.Browser;
import megamek.gateway.LiveGameHarness.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The player actions of protocol 0.8, played by browser seats against the real server: each becomes the packets a
 * Java client sends, and the engine decides. (A1 step-by-step movement; later milestones add their own tests here.)
 */
class PlayActionsLiveTest {

    static final File CLOSE_DUEL = new File("gateway/scenarios/GatewayTestCloseDuel.mms");

    private LiveGameHarness harness;
    private List<Player> players;

    @AfterEach
    void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    private void start(File scenario, java.util.function.Consumer<megamek.common.game.Game> configure)
          throws Exception {
        harness = new LiveGameHarness(scenario, configure);
        players = List.of(seat("Red Team", RED_UNIT), seat("Blue Team", BLUE_UNIT));
    }

    private Player seat(String name, int unitId) throws Exception {
        Browser browser = harness.browser();
        JsonNode joined = browser.join(name);
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        return new Player(browser, joined.get("playerId").asInt(), unitId);
    }

    static JsonNode unit(JsonNode state, int id) {
        for (JsonNode unit : state.get("units")) {
            if (unit.get("id").asInt() == id) {
                return unit;
            }
        }
        return null;
    }

    /**
     * Plays both seats until {@code ready} picks one: report phases are acknowledged, and any other turn of a seat that
     * isn't ready yet is passed, so the game moves on.
     */
    private Player until(Predicate<Player> ready, long seconds) throws Exception {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(seconds);
        while (System.currentTimeMillis() < deadline) {
            for (Player p : players) {
                p.pump(80);
                if (ready.test(p)) {
                    return p;
                }
                p.acknowledgeIfNeeded();
                String phase = (p.state == null) ? "" : p.state.path("phase").asText();
                if (LiveGameHarness.isTurnPhaseName(phase) && p.myTurn(phase)) {
                    JsonNode ack = p.request("{\"type\":\"pass\",\"unitId\":" + p.unitId + "}");
                    assertTrue(ack.get("sent").asBoolean(), ack.toString());
                    p.pump(300);
                }
            }
        }
        throw new AssertionError("timed out; phases seen: "
              + players.getFirst().browser.seen.stream().map(s -> s.path("phase").asText()).distinct().toList());
    }

    private static String stepsJson(String... steps) {
        return "[" + String.join(",", List.of(steps).stream().map(s -> "\"" + s + "\"").toList()) + "]";
    }

    // -----------------------------------------------------------------------------------------------------------------
    // A1 step-by-step movement
    // -----------------------------------------------------------------------------------------------------------------

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void stepByStepMovementWithAMidPathStop() throws Exception {
        start(CLOSE_DUEL, game -> { });
        Player mover = until(p -> p.myTurn("movement"), 120);
        JsonNode me = unit(mover.state, mover.unitId);
        int runMp = me.get("move").get("run").asInt();

        // Forward, turn right, forward: the engine compiles each step and counts its MP, as for the Java client's
        // step keys.
        JsonNode plan = mover.request("{\"type\":\"planMove\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\","
              + "\"steps\":" + stepsJson("forwards", "turn_right", "forwards") + "}");
        assertEquals("movePlan", plan.get("type").asText(), plan.toString());
        assertTrue(plan.get("legal").asBoolean(), plan.toString());
        List<String> stepNames = new ArrayList<>();
        plan.get("steps").forEach(s -> stepNames.add(s.get("step").asText()));
        assertEquals(List.of("forwards", "turn_right", "forwards"), stepNames);
        assertEquals(3, plan.get("mpUsed").asInt(), "one MP per step and per turn when walking");
        assertEquals(List.of(1, 2, 3), List.of(plan.get("steps").get(0).get("mpUsed").asInt(),
              plan.get("steps").get(1).get("mpUsed").asInt(), plan.get("steps").get(2).get("mpUsed").asInt()));
        assertEquals(runMp, plan.get("maxMp").asInt(), "walking gear allows up to run MP");
        assertTrue(plan.get("rolls").isArray());

        // The same steps built with the engine API, as MovementDisplay does.
        Seat seat = harness.seat(mover.playerId);
        MovePath[] javaPath = new MovePath[1];
        Seat.onClientThread(() -> {
            Entity entity = seat.client().getGame().getEntity(mover.unitId);
            MovePath path = new MovePath(seat.client().getGame(), entity);
            path.addStep(MoveStepType.FORWARDS);
            path.addStep(MoveStepType.TURN_RIGHT);
            path.addStep(MoveStepType.FORWARDS);
            javaPath[0] = path;
        });
        assertEquals(javaPath[0].getFinalCoords().getX(), plan.get("end").get("x").asInt());
        assertEquals(javaPath[0].getFinalCoords().getY(), plan.get("end").get("y").asInt());
        assertEquals(javaPath[0].getFinalFacing(), plan.get("facing").asInt());

        // A clicked hex extends the path from where the steps end.
        JsonNode two = mover.request("{\"type\":\"planMove\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\","
              + "\"steps\":" + stepsJson("forwards", "forwards") + "}");
        JsonNode leg = mover.request("{\"type\":\"planMove\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\","
              + "\"steps\":" + stepsJson("forwards") + ",\"to\":" + two.get("end") + "}");
        assertEquals(two.get("end"), leg.get("end"), leg.toString());
        assertEquals("forwards", leg.get("steps").get(0).get("step").asText());

        // The envelope from where the steps end has less MP to spend.
        JsonNode full = mover.request("{\"type\":\"moveOptions\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\"}");
        JsonNode after = mover.request("{\"type\":\"moveOptions\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\","
              + "\"steps\":" + stepsJson("forwards", "forwards") + "}");
        assertTrue(after.get("hexes").size() < full.get("hexes").size(), after.get("hexes").size() + " vs "
              + full.get("hexes").size());

        // Unknown or non-ground step types are refused by the gateway (they could not become a path).
        JsonNode bad = mover.request("{\"type\":\"planMove\",\"unitId\":" + mover.unitId + ",\"steps\":"
              + stepsJson("start_jump") + "}");
        assertEquals("bad-request", bad.get("code").asText(), bad.toString());

        // Stop mid-path: two steps of the run MP, sent as one path; the engine moves the unit exactly there.
        JsonNode ack = mover.request("{\"type\":\"move\",\"unitId\":" + mover.unitId + ",\"gear\":\"walk\","
              + "\"steps\":" + stepsJson("forwards", "forwards") + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        JsonNode end = two.get("end");
        Player moved = until(p -> (p == mover) && (p.state != null)
              && end.equals(unit(p.state, mover.unitId).get("pos")), 60);
        JsonNode unit = unit(moved.state, mover.unitId);
        assertEquals(two.get("facing").asInt(), unit.get("facing").asInt());
        assertFalse(unit.get("pos").equals(me.get("pos")), "the unit moved");
        assertNotNull(unit);
    }
}
