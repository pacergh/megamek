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

    // -----------------------------------------------------------------------------------------------------------------
    // A4 weapon modes, ammo and unjamming
    // -----------------------------------------------------------------------------------------------------------------

    static final File WEAPONS = new File("gateway/scenarios/GatewayTestWeapons.mms");

    private megamek.common.game.Game serverGame() {
        return (megamek.common.game.Game) harness.server.getGame();
    }

    /** Waits (pumping both seats) until the server's game satisfies {@code check}. */
    private void awaitServer(Predicate<megamek.common.game.Game> check, String what) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < deadline) {
            boolean[] ok = new boolean[1];
            harness.server.runUnderServerLock(() -> ok[0] = check.test(serverGame()));
            if (ok[0]) {
                return;
            }
            for (Player p : players) {
                p.pump(50);
            }
        }
        throw new AssertionError("the server never saw: " + what);
    }

    /** Switches a Rotary AC to another rate of fire: the engine's heat follows, and the server's weapon too. */
    private void switchMode(Player red) throws Exception {
        JsonNode plan = planAttack(red, BLUE_UNIT, null, null);
        JsonNode uac = null;
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("modes").size() >= 2) {
                uac = w;
                break;
            }
        }
        assertNotNull(uac, "a Rotary AC with modes: " + plan);
        String from = uac.get("mode").asText();
        String to = null;
        for (JsonNode m : uac.get("modes")) {
            if (!m.asText().equals(from)) {
                to = m.asText();
                break;
            }
        }
        int weaponId = uac.get("weaponId").asInt();
        JsonNode ack = red.request("{\"type\":\"setMode\",\"unitId\":" + RED_UNIT + ",\"weaponId\":" + weaponId
              + ",\"mode\":\"" + to + "\"}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        JsonNode after = weapon(planAttack(red, BLUE_UNIT, null, null), weaponId);
        assertEquals(to, after.get("mode").asText());
        assertTrue(after.get("heat").asInt() != uac.get("heat").asInt(),
              "the mode changes the shots and heat: " + uac + " -> " + after);
        String expected = to;
        awaitServer(g -> expected.equals(g.getEntity(RED_UNIT).getEquipment(weaponId).curMode().getName()),
              "the Rotary AC in mode " + to);
        JsonNode bad = red.request("{\"type\":\"setMode\",\"unitId\":" + RED_UNIT + ",\"weaponId\":" + weaponId
              + ",\"mode\":\"Warp\"}");
        assertEquals("bad-request", bad.get("code").asText());
    }

    /** Loads the LB 10-X from its other bin (standard / cluster): the server's weapon is loaded from it too. */
    private void switchAmmo(Player blue) throws Exception {
        JsonNode plan = planAttack(blue, RED_UNIT, null, null);
        JsonNode lbx = null;
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("ammo").size() >= 2) {
                lbx = w;
                break;
            }
        }
        assertNotNull(lbx, "an LB 10-X with two bins: " + plan);
        int current = lbx.get("ammoId").asInt();
        int other = -1;
        for (JsonNode a : lbx.get("ammo")) {
            if (a.get("ammoId").asInt() != current) {
                other = a.get("ammoId").asInt();
            }
        }
        int weaponId = lbx.get("weaponId").asInt();
        JsonNode ack = blue.request("{\"type\":\"setAmmo\",\"unitId\":" + BLUE_UNIT + ",\"weaponId\":" + weaponId
              + ",\"ammoId\":" + other + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        assertEquals(other, weapon(planAttack(blue, RED_UNIT, null, null), weaponId).get("ammoId").asInt());
        int loaded = other;
        awaitServer(g -> {
            var w = (megamek.common.equipment.WeaponMounted) g.getEntity(BLUE_UNIT).getEquipment(weaponId);
            return (w.getLinkedAmmo() != null) && (w.getLinkedAmmo().getEquipmentNum() == loaded);
        }, "the LB 10-X loaded from bin " + other);
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void weaponModesAndAmmoAreSwitchedAsTheJavaClientDoes() throws Exception {
        start(WEAPONS, game -> { });
        Player first = until(p -> p.myTurn("firing"), 150);
        if (first.unitId == RED_UNIT) {
            switchMode(first);
        } else {
            switchAmmo(first);
        }
        JsonNode ack = first.request("{\"type\":\"fire\",\"unitId\":" + first.unitId + ",\"weaponIds\":[]}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        Player second = until(p -> (p != first) && p.myTurn("firing"), 60);
        if (second.unitId == RED_UNIT) {
            switchMode(second);
        } else {
            switchAmmo(second);
        }
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void aJammedRotaryAutocannonIsUnjammedInTheMovementPhase() throws Exception {
        start(WEAPONS, game -> { });
        Player red = until(p -> (p.unitId == RED_UNIT) && p.myTurn("movement"), 150);
        // A Rotary AC jams in play: jam it in the server's game and in the seat's copy, as the server's entity update
        // after a jam would leave them.
        harness.server.runUnderServerLock(() -> jamRotary(serverGame().getEntity(RED_UNIT)));
        Seat seat = harness.seat(red.playerId);
        Seat.onClientThread(() -> jamRotary(seat.client().getGame().getEntity(RED_UNIT)));
        JsonNode envelope = red.request("{\"type\":\"moveOptions\",\"unitId\":" + RED_UNIT + ",\"gear\":\"walk\"}");
        assertTrue(envelope.get("canUnjam").asBoolean(), envelope.toString());
        JsonNode ack = red.request("{\"type\":\"move\",\"unitId\":" + RED_UNIT + ",\"steps\":[\"unjam_rac\"]}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        // The server turns the step into an unjam attempt, resolved at the end of the firing phase.
        awaitServer(g -> g.getEntity(RED_UNIT).isUnjammingRAC(), "Red unjamming its autocannon");
    }

    private static void jamRotary(Entity entity) {
        for (megamek.common.equipment.WeaponMounted w : entity.getWeaponList()) {
            if (w.getType().getAmmoType() == megamek.common.equipment.AmmoType.AmmoTypeEnum.AC_ROTARY) {
                w.setJammedImmediately(true);
                return;
            }
        }
        throw new AssertionError("no Rotary AC on " + entity.getShortName());
    }

    // -----------------------------------------------------------------------------------------------------------------
    // A5 charge, death from above, club, push
    // -----------------------------------------------------------------------------------------------------------------

    static final File JUMPERS = new File("gateway/scenarios/GatewayTestJumpers.mms");
    static final File CLUB = new File("gateway/scenarios/GatewayTestClub.mms");

    /**
     * Plans and sends a charge / DFA at the other unit; the server then has it as that unit's attack. The engine only
     * allows one at a unit that has finished moving, so the second unit to move makes it (the first stands still).
     */
    private void attackOnTheMove(String attack, String gear) throws Exception {
        start(JUMPERS, game -> { });
        Player mover = until(p -> p.myTurn("movement")
              && unit(p.state, (p.unitId == RED_UNIT) ? BLUE_UNIT : RED_UNIT).get("done").asBoolean(), 150);
        int targetId = (mover.unitId == RED_UNIT) ? BLUE_UNIT : RED_UNIT;
        String request = "\"unitId\":" + mover.unitId + ",\"gear\":\"" + gear + "\",\"attack\":\"" + attack
              + "\",\"targetId\":" + targetId;
        JsonNode plan = mover.request("{\"type\":\"planMove\"," + request + "}");
        assertEquals("movePlan", plan.get("type").asText(), plan.toString());
        JsonNode preview = plan.get("attack");
        assertEquals(attack, preview.get("kind").asText(), plan.toString());
        assertEquals(targetId, preview.get("targetId").asInt());
        assertTrue(plan.get("legal").asBoolean(), plan.toString());
        assertFalse(preview.get("toHit").isNull(), "the engine has a to-hit number: " + preview);
        assertTrue(preview.get("damage").asInt() > 0, preview.toString());
        assertTrue(preview.get("damageTaken").asInt() > 0, preview.toString());
        String last = plan.get("steps").get(plan.get("steps").size() - 1).get("step").asText();
        assertEquals(attack, last, "the path ends with the " + attack + " step");

        JsonNode ack = mover.request("{\"type\":\"move\"," + request + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        int id = mover.unitId;
        awaitServer(g -> "charge".equals(attack) ? g.getEntity(id).isCharging() : g.getEntity(id).isMakingDfa(),
              "the " + attack + " declared by unit " + id);
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void aChargeIsDeclaredWithItsMove() throws Exception {
        attackOnTheMove("charge", "walk");
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void deathFromAboveIsDeclaredWithItsJump() throws Exception {
        attackOnTheMove("dfa", "jump");
    }

    @Test
    @Timeout(value = 3, unit = TimeUnit.MINUTES)
    void aClubAndAPushAreOfferedAndTheEngineResolvesTheClub() throws Exception {
        start(CLUB, game -> { });
        Player red = until(p -> (p.unitId == RED_UNIT) && p.myTurn("physical"), 180);
        JsonNode plan = red.request("{\"type\":\"planPhysical\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + BLUE_UNIT + "}");
        JsonNode club = null;
        JsonNode push = null;
        for (JsonNode o : plan.get("options")) {
            if ("club".equals(o.get("attack").asText())) {
                club = o;
            } else if ("push".equals(o.get("attack").asText())) {
                push = o;
            }
        }
        assertNotNull(club, "the Hatchetman's hatchet: " + plan);
        assertNotNull(push, plan.toString());
        assertFalse(club.get("toHit").isNull(), club.toString());
        assertEquals(9, club.get("damage").asInt(), "a hatchet does a fifth of the 'Mek's 45 tons: " + club);

        JsonNode ack = red.request("{\"type\":\"physical\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + BLUE_UNIT
              + ",\"attack\":\"club\"}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        Player after = until(p -> (p == red) && (p.state != null)
              && "physical_report".equals(p.state.path("phase").asText()), 90);
        boolean reported = false;
        for (JsonNode line : after.state.get("log")) {
            reported |= line.get("text").asText().contains("Hatchet");
        }
        assertTrue(reported, "the engine reported the hatchet attack: " + after.state.get("log"));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // A6 stance: prone, stand up, hull down
    // -----------------------------------------------------------------------------------------------------------------

    private static List<String> stances(JsonNode envelope) {
        List<String> stances = new ArrayList<>();
        envelope.get("stances").forEach(s -> stances.add(s.asText()));
        return stances;
    }

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void goingProneAndStandingUpAreMovementStepsTheEngineCosts() throws Exception {
        start(CLOSE_DUEL, game -> game.getOptions()
              .getOption(megamek.common.options.OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_HULL_DOWN).setValue(true));
        Player mover = until(p -> p.myTurn("movement"), 150);
        int id = mover.unitId;
        JsonNode envelope = mover.request("{\"type\":\"moveOptions\",\"unitId\":" + id + ",\"gear\":\"walk\"}");
        assertEquals(List.of("go_prone", "hull_down"), stances(envelope), "a standing 'Mek with the hull-down option");

        JsonNode prone = mover.request("{\"type\":\"planMove\",\"unitId\":" + id + ",\"steps\":[\"go_prone\"]}");
        assertTrue(prone.get("legal").asBoolean(), prone.toString());
        assertEquals(1, prone.get("mpUsed").asInt(), "going prone costs 1 MP");
        JsonNode afterProne = mover.request("{\"type\":\"moveOptions\",\"unitId\":" + id + ",\"gear\":\"walk\","
              + "\"steps\":[\"go_prone\"]}");
        assertTrue(stances(afterProne).contains("get_up"), "from prone: stand up — " + stances(afterProne));

        JsonNode ack = mover.request("{\"type\":\"move\",\"unitId\":" + id + ",\"steps\":[\"go_prone\"]}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        awaitServer(g -> g.getEntity(id).isProne(), "unit " + id + " prone");

        // Next round: standing up costs MP and calls for a piloting roll, as the engine counts it.
        int round = mover.state.get("round").asInt();
        Player again = until(p -> (p == mover) && p.myTurn("movement") && (p.state.get("round").asInt() > round), 150);
        assertTrue(unit(again.state, id).get("prone").asBoolean(), "still prone in the next round");
        JsonNode standing = again.request("{\"type\":\"moveOptions\",\"unitId\":" + id + ",\"gear\":\"walk\"}");
        assertTrue(stances(standing).contains("get_up"), stances(standing).toString());
        JsonNode getUp = again.request("{\"type\":\"planMove\",\"unitId\":" + id + ",\"steps\":[\"get_up\"]}");
        assertTrue(getUp.get("legal").asBoolean(), getUp.toString());
        assertEquals(2, getUp.get("mpUsed").asInt(), "standing up costs 2 MP");
        assertFalse(getUp.get("rolls").isEmpty(), "standing up needs a piloting roll: " + getUp);
        JsonNode stand = again.request("{\"type\":\"move\",\"unitId\":" + id + ",\"steps\":[\"get_up\"]}");
        assertTrue(stand.get("sent").asBoolean(), stand.toString());
        // The roll decides whether it stands or falls. Standing, the unit's move is over (done; or, if it moved last,
        // the phase has moved on). Failing, it stays prone and the engine hands it the turn again to try once more
        // (a SpecificEntityTurn) — found when this test failed one run in a few; either way the engine has played the
        // attempt and charged its 2 MP.
        int moveRound = again.state.get("round").asInt();
        try {
            awaitServer(g -> g.getEntity(id).isDone() || !g.getPhase().isMovement()
                  || (g.getCurrentRound() > moveRound) || (g.getEntity(id).mpUsed >= 2), "unit " + id + " tried to stand");
        } catch (AssertionError e) {
            String[] server = new String[1];
            harness.server.runUnderServerLock(() -> {
                megamek.common.game.Game g = serverGame();
                Entity u = g.getEntity(id);
                server[0] = g.getPhase() + " round " + g.getCurrentRound() + " turn " + g.getTurn() + " unit prone "
                      + u.isProne() + " done " + u.isDone() + " pos " + u.getPosition() + " mp " + u.mpUsed;
            });
            throw new AssertionError(e.getMessage() + " — server: " + server[0] + "; plan " + getUp, e);
        }
    }
}
