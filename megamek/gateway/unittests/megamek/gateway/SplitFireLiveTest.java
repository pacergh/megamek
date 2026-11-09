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
import megamek.gateway.LiveGameHarness.Browser;
import megamek.gateway.LiveGameHarness.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * M1 (protocol 0.9) split fire, played by a browser seat against the real server: weapons held at one target are put in
 * the seat's game while the engine computes the next target's to-hit (as the Java firing display does with
 * {@code game.addAction}), so the preview carries the secondary-target modifier and the engine's choice of primary
 * target — and the server resolves the declaration at exactly the previewed numbers.
 */
class SplitFireLiveTest {

    static final File SPLIT_FIRE = new File("gateway/scenarios/GatewayTestSplitFire.mms");
    /** Ahead of the Rifleman (its forward arc). */
    static final int MARAUDER = 201;
    static final int SHADOW_HAWK = 202;
    /** To its right (west), outside the forward arc. */
    static final int WOLVERINE = 203;

    private LiveGameHarness harness;
    private List<Player> players;

    @AfterEach
    void tearDown() {
        if (harness != null) {
            harness.close();
        }
    }

    private Player red() {
        return players.getFirst();
    }

    private void start() throws Exception {
        harness = new LiveGameHarness(SPLIT_FIRE, game -> { });
        players = List.of(seat("Red Team", RED_UNIT), seat("Blue Team", MARAUDER));
    }

    private Player seat(String name, int unitId) throws Exception {
        Browser browser = harness.browser();
        JsonNode joined = browser.join(name);
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        return new Player(browser, joined.get("playerId").asInt(), unitId);
    }

    /**
     * Plays both seats until {@code ready} picks one: report phases are acknowledged, and any other turn is passed
     * with the first of the seat's units that hasn't acted (Blue has three).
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
                    for (JsonNode unit : p.state.get("units")) {
                        if ((unit.get("ownerId").asInt() == p.playerId) && !unit.get("done").asBoolean()
                              && unit.get("deployed").asBoolean() && !unit.get("destroyed").asBoolean()) {
                            JsonNode ack = p.request("{\"type\":\"pass\",\"unitId\":" + unit.get("id").asInt() + "}");
                            assertTrue(ack.get("sent").asBoolean(), ack.toString());
                            break;
                        }
                    }
                    p.pump(300);
                }
            }
        }
        throw new AssertionError("timed out; phases seen: "
              + players.getFirst().browser.seen.stream().map(s -> s.path("phase").asText()).distinct().toList());
    }

    private Player redFiring() throws Exception {
        return until(p -> (p.unitId == RED_UNIT) && p.myTurn("firing"), 150);
    }

    private static JsonNode plan(Player p, int targetId, String declared) throws Exception {
        JsonNode plan = p.request("{\"type\":\"planAttack\",\"unitId\":" + p.unitId + ",\"targetId\":" + targetId
              + ((declared != null) ? ",\"declared\":" + declared : "") + "}");
        assertEquals("attackPlan", plan.get("type").asText(), plan.toString());
        return plan;
    }

    private static String held(int targetId, int weaponId) {
        return "[{\"targetId\":" + targetId + ",\"weaponIds\":[" + weaponId + "]}]";
    }

    private static JsonNode weapon(JsonNode plan, int weaponId) {
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("weaponId").asInt() == weaponId) {
                return w;
            }
        }
        throw new AssertionError("no weapon " + weaponId + " in " + plan);
    }

    /** Weapons that can fire at the plan's target, by id. */
    private static List<Integer> usable(JsonNode plan) {
        List<Integer> ids = new ArrayList<>();
        for (JsonNode w : plan.get("weapons")) {
            if (w.get("canFire").asBoolean() && !w.get("toHit").isNull()) {
                ids.add(w.get("weaponId").asInt());
            }
        }
        return ids;
    }

    private static JsonNode role(JsonNode plan, int targetId) {
        for (JsonNode r : plan.get("targets")) {
            if (r.get("targetId").asInt() == targetId) {
                return r;
            }
        }
        throw new AssertionError("no role for " + targetId + " in " + plan.get("targets"));
    }

    private static boolean inArc(JsonNode plan, JsonNode state, int unitId) {
        JsonNode pos = PlayActionsLiveTest.unit(state, unitId).get("pos");
        for (JsonNode hex : plan.get("arc")) {
            if (hex.equals(pos)) {
                return true;
            }
        }
        return false;
    }

    /** The engine's resolved attack of that weapon at that target in this round's firing report. */
    private JsonNode resolved(int targetId, String weaponName) throws Exception {
        Player after = until(p -> (p == red()) && (p.state != null)
              && "firing_report".equals(p.state.path("phase").asText()), 90);
        for (JsonNode attack : after.state.get("attacks")) {
            if ((attack.get("attackerId").asInt() == RED_UNIT) && (attack.get("targetId").asInt() == targetId)
                  && weaponName.equals(attack.get("weapon").asText())) {
                return attack;
            }
        }
        throw new AssertionError("no resolved " + weaponName + " at #" + targetId + " in " + after.state.get("attacks"));
    }

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void aSecondTargetInTheForwardArcShowsPlusOneAndTheServerResolvesIt() throws Exception {
        start();
        Player red = redFiring();
        JsonNode marauder = plan(red, MARAUDER, null);
        JsonNode shadowHawk = plan(red, SHADOW_HAWK, null);
        assertTrue(inArc(marauder, red.state, MARAUDER) && inArc(marauder, red.state, SHADOW_HAWK),
              "both are ahead of the Rifleman: " + marauder.get("arc"));
        // Alone, a target is its own primary.
        assertEquals(1, marauder.get("targets").size());
        assertTrue(role(marauder, MARAUDER).get("primary").asBoolean());

        int first = usable(marauder).getFirst();
        int second = usable(shadowHawk).stream().filter(w -> w != first).findFirst().orElseThrow();

        // The Shadow Hawk with a weapon held at the Marauder: every number is the engine's +1 (secondary target in
        // the forward arc), the held weapon can't fire again, and the roles say who is primary.
        JsonNode split = plan(red, SHADOW_HAWK, held(MARAUDER, first));
        assertFalse(weapon(split, first).get("canFire").asBoolean(), "the held weapon is spoken for");
        int compared = 0;
        for (JsonNode w : split.get("weapons")) {
            JsonNode alone = weapon(shadowHawk, w.get("weaponId").asInt());
            if (!w.get("toHit").isNull() && !alone.get("toHit").isNull()) {
                assertEquals(alone.get("toHit").asInt() + 1, w.get("toHit").asInt(), w + " vs " + alone);
                assertTrue(w.get("reason").asText().contains("secondary target"), w.get("reason").asText());
                compared++;
            }
        }
        assertTrue(compared > 0, "some weapon reaches the Shadow Hawk: " + split);
        assertEquals(2, split.get("targets").size(), split.get("targets").toString());
        assertTrue(role(split, MARAUDER).get("primary").asBoolean());
        JsonNode secondary = role(split, SHADOW_HAWK);
        assertFalse(secondary.get("primary").asBoolean());
        assertEquals(1, secondary.get("modifier").asInt());

        // The preview left the seat's game as it was (no queued actions, the weapon not marked as fired).
        JsonNode again = plan(red, SHADOW_HAWK, null);
        assertEquals(shadowHawk.get("weapons"), again.get("weapons"));

        // Both ahead: the one declared first is the primary, so holding the Shadow Hawk first makes the Marauder +1.
        JsonNode reversed = plan(red, MARAUDER, held(SHADOW_HAWK, second));
        assertTrue(role(reversed, SHADOW_HAWK).get("primary").asBoolean());
        assertEquals(1, role(reversed, MARAUDER).get("modifier").asInt());
        assertEquals(weapon(marauder, first).get("toHit").asInt() + 1, weapon(reversed, first).get("toHit").asInt());

        // Fire both in one declaration: the server resolves each at the previewed number.
        String secondName = weapon(split, second).get("name").asText();
        String firstName = weapon(marauder, first).get("name").asText();
        JsonNode ack = red.request("{\"type\":\"fire\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + SHADOW_HAWK
              + ",\"weaponIds\":[" + second + "],\"declared\":" + held(MARAUDER, first) + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        assertEquals(weapon(split, second).get("toHit").asInt(), resolved(SHADOW_HAWK, secondName).get("toHit").asInt(),
              "the secondary target's shot as previewed");
        assertEquals(weapon(marauder, first).get("toHit").asInt(), resolved(MARAUDER, firstName).get("toHit").asInt(),
              "the primary target's shot as previewed");
    }

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void aTargetAheadIsPrimaryEvenWhenASideTargetWasHeldFirst() throws Exception {
        start();
        Player red = redFiring();
        JsonNode marauder = plan(red, MARAUDER, null);
        JsonNode wolverine = plan(red, WOLVERINE, null);
        assertFalse(inArc(marauder, red.state, WOLVERINE), "the Wolverine is outside the forward arc");
        List<Integer> armWeapons = usable(wolverine);
        assertFalse(armWeapons.isEmpty(), "the arm weapons reach the side: " + wolverine);
        int side = armWeapons.getFirst();
        int ahead = usable(marauder).stream().filter(w -> w != side).findFirst().orElseThrow();

        // The side target was held first, but the engine makes the target in the forward arc primary: the Marauder's
        // numbers are as if alone, and the Wolverine becomes a secondary target outside the arc (the rules module's
        // secondary-arc modifier: +1 under the core rules, +2 under Total Warfare).
        int arcMod = megamek.common.game.Game.rulesManager.getRulesTarget().getSecondaryArcModifier();
        JsonNode split = plan(red, MARAUDER, held(WOLVERINE, side));
        assertTrue(role(split, MARAUDER).get("primary").asBoolean(), split.get("targets").toString());
        JsonNode secondary = role(split, WOLVERINE);
        assertFalse(secondary.get("primary").asBoolean());
        assertEquals(arcMod, secondary.get("modifier").asInt(), "secondary target outside the forward arc");
        assertEquals(weapon(marauder, ahead).get("toHit"), weapon(split, ahead).get("toHit"));
        // Fire sends the forward-arc attack first, as the Java client's Done does, so the order sent doesn't matter.
        assertEquals(MARAUDER, split.get("targets").get(0).get("targetId").asInt());

        // And the Wolverine re-planned with the Marauder held shows that modifier on every weapon.
        JsonNode sideSplit = plan(red, WOLVERINE, held(MARAUDER, ahead));
        assertEquals(weapon(wolverine, side).get("toHit").asInt() + arcMod, weapon(sideSplit, side).get("toHit").asInt());

        JsonNode ack = red.request("{\"type\":\"fire\",\"unitId\":" + RED_UNIT + ",\"targetId\":" + MARAUDER
              + ",\"weaponIds\":[" + ahead + "],\"declared\":" + held(WOLVERINE, side) + "}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        String sideName = weapon(wolverine, side).get("name").asText();
        String aheadName = weapon(marauder, ahead).get("name").asText();
        assertEquals(weapon(sideSplit, side).get("toHit").asInt(), resolved(WOLVERINE, sideName).get("toHit").asInt(),
              "the side target resolved as a secondary target");
        assertEquals(weapon(marauder, ahead).get("toHit").asInt(), resolved(MARAUDER, aheadName).get("toHit").asInt(),
              "the target ahead resolved as the primary");
        assertNotNull(red.state);
    }
}
