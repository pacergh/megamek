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

    // -----------------------------------------------------------------------------------------------------------------
    // A2 torso twist / arm flip
    // -----------------------------------------------------------------------------------------------------------------

    private static JsonNode planAttack(Player p, int targetId, Integer twist, Boolean flip) throws Exception {
        JsonNode plan = p.request("{\"type\":\"planAttack\",\"unitId\":" + p.unitId + ",\"targetId\":" + targetId
              + ((twist != null) ? ",\"twist\":" + twist : "") + ((flip != null) ? ",\"flipArms\":" + flip : "") + "}");
        assertEquals("attackPlan", plan.get("type").asText(), plan.toString());
        return plan;
    }

    private static long impossible(JsonNode plan) {
        long n = 0;
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("toHit").isNull()) {
                n++;
            }
        }
        return n;
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void torsoTwistAndArmFlipChangeTheArcAndTheEngineAppliesThem() throws Exception {
        start(CLOSE_DUEL, game -> { });
        Player shooter = until(p -> p.myTurn("firing"), 150);
        int targetId = (shooter.unitId == RED_UNIT) ? BLUE_UNIT : RED_UNIT;
        int facing = unit(shooter.state, shooter.unitId).get("facing").asInt();
        int right = (facing + 1) % 6;

        JsonNode plain = planAttack(shooter, targetId, null, null);
        assertEquals(facing, plain.get("secondaryFacing").asInt());
        List<Integer> twists = new ArrayList<>();
        plain.get("twists").forEach(t -> twists.add(t.asInt()));
        assertTrue(twists.containsAll(List.of(facing, right, (facing + 5) % 6)), twists.toString());
        assertTrue(plain.get("arc").size() > 10, "the forward arc covers part of the board");

        // The engine's numbers and arc as if twisted one hexside right; the seat's own copy is left as it was.
        JsonNode twisted = planAttack(shooter, targetId, right, null);
        assertEquals(right, twisted.get("secondaryFacing").asInt());
        assertFalse(twisted.get("arc").equals(plain.get("arc")), "the arc turns with the torso");
        assertEquals(facing, planAttack(shooter, targetId, null, null).get("secondaryFacing").asInt());

        // Flipped arms fire backwards: the arm weapons can no longer reach a target ahead.
        if (plain.get("canFlipArms").asBoolean()) {
            JsonNode flipped = planAttack(shooter, targetId, null, true);
            assertTrue(flipped.get("armsFlipped").asBoolean());
            assertTrue(impossible(flipped) > impossible(plain), impossible(flipped) + " vs " + impossible(plain));
        }

        // Fire from the twisted torso: the engine applies the twist (a TorsoTwistAction) with the attack.
        List<Integer> usable = new ArrayList<>();
        twisted.get("weapons").forEach(w -> {
            if (w.get("canFire").asBoolean() && !w.get("toHit").isNull()) {
                usable.add(w.get("weaponId").asInt());
            }
        });
        JsonNode ack = shooter.request("{\"type\":\"fire\",\"unitId\":" + shooter.unitId + ",\"targetId\":" + targetId
              + ",\"weaponIds\":" + usable + ",\"twist\":" + right + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        Player after = until(p -> (p == shooter) && (p.state != null)
              && "firing_report".equals(p.state.path("phase").asText()), 90);
        assertEquals(right, unit(after.state, shooter.unitId).get("secondaryFacing").asInt(),
              "the engine twisted the torso");
    }

    // -----------------------------------------------------------------------------------------------------------------
    // A3 aimed and called shots
    // -----------------------------------------------------------------------------------------------------------------

    private static JsonNode weapon(JsonNode plan, int weaponId) {
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("weaponId").asInt() == weaponId) {
                return w;
            }
        }
        return null;
    }

    /** The engine's resolved attack of that weapon in this round's firing report, as the attacker's seat sees it. */
    private JsonNode resolved(Player shooter, String weaponName) throws Exception {
        Player after = until(p -> (p == shooter) && (p.state != null)
              && "firing_report".equals(p.state.path("phase").asText()), 90);
        for (JsonNode attack : after.state.get("attacks")) {
            if ((attack.get("attackerId").asInt() == shooter.unitId) && weaponName.equals(attack.get("weapon").asText())) {
                return attack;
            }
        }
        throw new AssertionError("no resolved " + weaponName + " in " + after.state.get("attacks"));
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void anAimedShotAtAnImmobileTargetIsResolvedAsAimed() throws Exception {
        // Blue's Marauder is shut down: immobile, so it can be aimed at (TW: aimed shots against immobile targets).
        start(CLOSE_DUEL, game -> game.getEntity(BLUE_UNIT).setShutDown(true));
        Player red = until(p -> (p.unitId == RED_UNIT) && p.myTurn("firing"), 150);

        JsonNode plain = planAttack(red, BLUE_UNIT, null, null);
        assertEquals("immobile", plain.get("aimMode").asText(), plain.toString());
        List<String> aimable = new ArrayList<>();
        plain.get("aimable").forEach(a -> aimable.add(a.asText()));
        assertTrue(aimable.contains("HD") && aimable.contains("CT"), aimable.toString());

        JsonNode aimed = red.request("{\"type\":\"planAttack\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + BLUE_UNIT
              + ",\"aimAt\":\"HD\"}");
        assertEquals("HD", aimed.get("aimAt").asText());
        // Aiming at an immobile 'Mek's head trades the immobile bonus for a penalty: the engine's numbers change.
        JsonNode chosen = null;
        for (JsonNode w : aimed.get("weapons")) {
            JsonNode before = weapon(plain, w.get("weaponId").asInt());
            if (w.get("aimable").asBoolean() && !w.get("toHit").isNull() && !before.get("toHit").isNull()
                  && w.get("canFire").asBoolean()) {
                assertTrue(w.get("toHit").asInt() > before.get("toHit").asInt(), w + " vs " + before);
                chosen = w;
            }
        }
        assertNotNull(chosen, "an aimable weapon in range: " + aimed);

        JsonNode ack = red.request("{\"type\":\"fire\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + BLUE_UNIT
              + ",\"weaponIds\":[" + chosen.get("weaponId").asInt() + "],\"aimAt\":\"HD\"}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        JsonNode attack = resolved(red, chosen.get("name").asText());
        assertEquals(chosen.get("toHit").asInt(), attack.get("toHit").asInt(), "the engine resolved the aimed shot: " + attack);
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void aCalledShotIsSentAndResolvedWithItsModifier() throws Exception {
        start(CLOSE_DUEL, game -> game.getOptions()
              .getOption(megamek.common.options.OptionsConstants.ADVANCED_COMBAT_TAC_OPS_CALLED_SHOTS).setValue(true));
        Player shooter = until(p -> p.myTurn("firing"), 150);
        int targetId = (shooter.unitId == RED_UNIT) ? BLUE_UNIT : RED_UNIT;

        JsonNode plain = planAttack(shooter, targetId, null, null);
        List<String> calls = new ArrayList<>();
        plain.get("calls").forEach(c -> calls.add(c.asText()));
        assertEquals(List.of("high", "low", "left", "right"), calls, "a 'Mek can be called high or low too");
        JsonNode high = shooter.request("{\"type\":\"planAttack\",\"unitId\":" + shooter.unitId + ",\"targetId\":"
              + targetId + ",\"called\":\"high\"}");
        assertEquals("high", high.get("called").asText());
        JsonNode chosen = null;
        for (JsonNode w : high.get("weapons")) {
            JsonNode before = weapon(plain, w.get("weaponId").asInt());
            if (!w.get("toHit").isNull() && !before.get("toHit").isNull() && w.get("canFire").asBoolean()) {
                assertEquals(before.get("toHit").asInt() + 3, w.get("toHit").asInt(), "a called shot is +3: " + w);
                chosen = w;
            }
        }
        assertNotNull(chosen, "a weapon in range: " + high);
        // The seat's own copy is left uncalled after the preview.
        JsonNode again = planAttack(shooter, targetId, null, null);
        assertEquals(weapon(plain, chosen.get("weaponId").asInt()).get("toHit"),
              weapon(again, chosen.get("weaponId").asInt()).get("toHit"));

        JsonNode ack = shooter.request("{\"type\":\"fire\",\"unitId\":" + shooter.unitId + ",\"targetId\":" + targetId
              + ",\"weaponIds\":[" + chosen.get("weaponId").asInt() + "],\"called\":\"high\"}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        JsonNode attack = resolved(shooter, chosen.get("name").asText());
        assertEquals(chosen.get("toHit").asInt(), attack.get("toHit").asInt(), "the engine resolved the called shot: " + attack);
    }
}
