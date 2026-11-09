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
import megamek.common.MMRandom;
import megamek.common.Player;
import megamek.common.board.Coords;
import megamek.common.compute.Compute;
import megamek.common.equipment.Minefield;
import megamek.gateway.LiveGameHarness.Browser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * M2 (protocol 0.9) minefields, played by browser seats against the real server on a scenario with seeded minefields
 * ({@code GatewayTestMinefield.mms}): what each side sees is what the engine told it; laying them in the minefield
 * deployment phase becomes the Java display's packets (and what that display wouldn't send is refused); a unit that
 * walks into one sets it off (an alert); infantry clears one with the engine's movement step.
 */
class MinefieldLiveTest {

    static final File MINEFIELD = new File("gateway/scenarios/GatewayTestMinefield.mms");
    static final int PLATOON = 102;
    static final int MARAUDER = 201;
    /** Seeded: Red's conventional minefield under the platoon (1006), Blue's in front of the Rifleman (1511). */
    static final JsonNode RED_SEEDED = position(9, 5);
    static final JsonNode BLUE_SEEDED = position(14, 10);

    private LiveGameHarness harness;
    private List<LiveGameHarness.Player> players;
    private Browser spectator;

    @AfterEach
    void tearDown() {
        Compute.setRNG(MMRandom.R_DEFAULT);
        if (harness != null) {
            harness.close();
        }
    }

    private static JsonNode position(int x, int y) {
        return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("x", x).put("y", y);
    }

    private LiveGameHarness.Player red() {
        return players.get(0);
    }

    private LiveGameHarness.Player blue() {
        return players.get(1);
    }

    private void start() throws Exception {
        harness = new LiveGameHarness(MINEFIELD, game -> { });
        spectator = harness.browser();
        players = List.of(seat("Red Team", RED_UNIT), seat("Blue Team", MARAUDER));
    }

    private LiveGameHarness.Player seat(String name, int unitId) throws Exception {
        Browser browser = harness.browser();
        JsonNode joined = browser.join(name);
        assertEquals("joined", joined.path("type").asText(), String.valueOf(joined));
        return new LiveGameHarness.Player(browser, joined.get("playerId").asInt(), unitId);
    }

    private megamek.common.game.Game serverGame() {
        return (megamek.common.game.Game) harness.server.getGame();
    }

    /**
     * Plays both seats until {@code ready} picks one: reports are acknowledged, the minefield phase is passed (lays
     * none), and any other turn passes the seat's first unit that hasn't acted.
     */
    private LiveGameHarness.Player until(Predicate<LiveGameHarness.Player> ready, long seconds) throws Exception {
        long deadline = System.currentTimeMillis() + TimeUnit.SECONDS.toMillis(seconds);
        while (System.currentTimeMillis() < deadline) {
            for (LiveGameHarness.Player p : players) {
                p.pump(80);
                if (ready.test(p)) {
                    return p;
                }
                p.acknowledgeIfNeeded();
                String phase = (p.state == null) ? "" : p.state.path("phase").asText();
                if (LiveGameHarness.isTurnPhaseName(phase) && p.myTurn(phase)) {
                    if ("deploy_minefields".equals(phase)) {
                        JsonNode ack = p.request("{\"type\":\"layMines\",\"minefields\":[]}");
                        assertTrue(ack.get("sent").asBoolean(), ack.toString());
                    } else {
                        for (JsonNode unit : p.state.get("units")) {
                            if ((unit.get("ownerId").asInt() == p.playerId) && !unit.get("done").asBoolean()
                                  && unit.get("deployed").asBoolean() && !unit.get("destroyed").asBoolean()) {
                                JsonNode ack = p.request("{\"type\":\"pass\",\"unitId\":" + unit.get("id").asInt() + "}");
                                assertTrue(ack.get("sent").asBoolean(), ack.toString());
                                break;
                            }
                        }
                    }
                    p.pump(300);
                }
            }
        }
        throw new AssertionError("timed out; phases seen: "
              + players.getFirst().browser.seen.stream().map(s -> s.path("phase").asText()).distinct().toList());
    }

    private void awaitServer(Predicate<megamek.common.game.Game> check, String what) throws Exception {
        long deadline = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < deadline) {
            boolean[] ok = new boolean[1];
            harness.server.runUnderServerLock(() -> ok[0] = check.test(serverGame()));
            if (ok[0]) {
                return;
            }
            for (LiveGameHarness.Player p : players) {
                p.pump(50);
            }
        }
        throw new AssertionError("the server never saw: " + what);
    }

    /** The minefields in a state frame (none when the field is absent). */
    private static List<JsonNode> mines(JsonNode state) {
        List<JsonNode> mines = new ArrayList<>();
        if ((state != null) && state.has("minefields")) {
            state.get("minefields").forEach(mines::add);
        }
        return mines;
    }

    private static List<JsonNode> positions(JsonNode state) {
        return mines(state).stream().map(m -> m.get("pos")).toList();
    }

    private static JsonNode mineAt(JsonNode state, JsonNode pos, String type) {
        return mines(state).stream().filter(m -> m.get("pos").equals(pos) && type.equals(m.get("type").asText()))
              .findFirst().orElse(null);
    }

    private JsonNode spectatorState() throws InterruptedException {
        JsonNode latest = null;
        long until = System.currentTimeMillis() + 1500;
        while (System.currentTimeMillis() < until) {
            JsonNode f = spectator.frames.poll(50, TimeUnit.MILLISECONDS);
            if ((f != null) && "state".equals(f.path("type").asText())) {
                latest = f;
            }
        }
        return latest;
    }

    private static String laid(int x, int y, String type, String extra) {
        return "{\"at\":{\"x\":" + x + ",\"y\":" + y + "},\"type\":\"" + type + "\"" + extra + "}";
    }

    // -----------------------------------------------------------------------------------------------------------------

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void minefieldsAreLaidInTheirPhaseAndOnlyTheirOwnersSeeThem() throws Exception {
        start();
        LiveGameHarness.Player red = until(p -> (p == red()) && p.myTurn("deploy_minefields"), 120);
        blue().pump(500);

        // The seeded minefields, as the engine told each side: its own only. The spectator feed sees both.
        assertEquals(List.of(RED_SEEDED), positions(red.state), "Red knows its own minefield only");
        assertEquals(List.of(BLUE_SEEDED), positions(blue().state), "Blue knows its own minefield only");
        JsonNode own = mines(red.state).getFirst();
        assertEquals("conventional", own.get("type").asText());
        assertEquals(10, own.get("density").asInt());
        assertEquals(red.playerId, own.get("ownerId").asInt());
        assertTrue(own.get("setting").isNull());
        JsonNode seen = spectatorState();
        assertNotNull(seen, "the spectator feed keeps sending states");
        assertTrue(positions(seen).containsAll(List.of(RED_SEEDED, BLUE_SEEDED)), positions(seen).toString());

        // Red's allotment, as the Java minefield display reads it, and the densities its dialog offers.
        JsonNode allotment = red.request("{\"type\":\"mineOptions\"}");
        assertEquals("mineAllotment", allotment.get("type").asText(), allotment.toString());
        assertEquals("[{\"type\":\"conventional\",\"count\":1},{\"type\":\"vibrabomb\",\"count\":1}]",
              allotment.get("mines").toString());
        assertEquals("[30,25,20,15,10,5]", allotment.get("densities").toString());
        assertEquals(10, allotment.get("minSetting").asInt());
        assertEquals(200, allotment.get("maxSetting").asInt());

        // What the Java display wouldn't let a player place is refused, and nothing is sent.
        for (String bad : List.of(
              "[" + laid(3, 3, "conventional", "") + "," + laid(4, 4, "conventional", "") + "]", // only one left
              "[" + laid(3, 3, "vibrabomb", ",\"density\":20,\"setting\":5") + "]",               // setting 10-200
              "[" + laid(9, 5, "conventional", "") + "]",                                          // one there already
              "[" + laid(3, 3, "inferno", "") + "]",                                               // none to lay
              "[" + laid(3, 3, "conventional", ",\"density\":12") + "]",                           // not a density
              "[" + laid(40, 3, "conventional", "") + "]")) {                                      // off the map
            JsonNode refused = red.request("{\"type\":\"layMines\",\"minefields\":" + bad + "}");
            assertFalse(refused.get("sent").asBoolean(), bad + " -> " + refused);
            assertEquals("bad-request", refused.get("code").asText(), refused.toString());
        }
        red.pump(300);
        assertEquals("deploy_minefields", red.state.path("phase").asText(), "still Red's minefield turn");

        // Lay both: one packet, as the display's Done; the server places them.
        JsonNode ack = red.request("{\"type\":\"layMines\",\"minefields\":[" + laid(5, 12, "conventional",
              ",\"density\":20") + "," + laid(6, 12, "vibrabomb", ",\"density\":15,\"setting\":60") + "]}");
        assertTrue(ack.get("sent").asBoolean(), ack.toString());
        awaitServer(g -> g.getMinefields(new Coords(5, 12)).stream().anyMatch(mf ->
                    (mf.getType() == Minefield.TYPE_CONVENTIONAL) && (mf.getDensity() == 20)
                          && (mf.getPlayerId() == red.playerId))
                    && g.getMinefields(new Coords(6, 12)).stream().anyMatch(mf ->
                    (mf.getType() == Minefield.TYPE_VIBRABOMB) && (mf.getSetting() == 60)),
              "Red's conventional minefield at 0613 and vibrabomb at 0713");
        awaitServer(g -> g.getMinefields(new Coords(6, 12)).stream().anyMatch(g::containsVibrabomb),
              "the vibrabomb in the server's vibrabomb list");

        // The game moves on; Red sees its new minefields, Blue still only its own.
        until(p -> (p == red()) && (p.state != null) && !"deploy_minefields".equals(p.state.path("phase").asText())
              && (mineAt(p.state, position(6, 12), "vibrabomb") != null), 60);
        JsonNode vibrabomb = mineAt(red().state, position(6, 12), "vibrabomb");
        assertEquals(15, vibrabomb.get("density").asInt());
        assertEquals(60, vibrabomb.get("setting").asInt());
        assertNotNull(mineAt(red().state, position(5, 12), "conventional"));
        blue().pump(800);
        assertEquals(List.of(BLUE_SEEDED), positions(blue().state), "Blue doesn't know of Red's minefields");
        harness.server.runUnderServerLock(() -> {
            Player serverRed = serverGame().getPlayer(red.playerId);
            assertEquals(0, serverRed.getMinefieldCount(Minefield.TYPE_CONVENTIONAL), "the allotment was spent");
        });
    }

    /**
     * Every d6 a six: the minefield goes off, the clearing succeeds. Other random numbers stay random (a constant one
     * could spin a "pick until different" loop). Only while the test needs it.
     */
    static final class Sixes extends MMRandom {
        private final java.util.Random random = new java.util.Random();

        @Override
        public int randomInt(int maxValue) {
            return (maxValue == 6) ? 5 : random.nextInt(maxValue);
        }

        @Override
        public float randomFloat() {
            return random.nextFloat();
        }
    }

    @Test
    @Timeout(value = 4, unit = TimeUnit.MINUTES)
    void aUnitSetsOffAMinefieldAndInfantryClearsOne() throws Exception {
        start();
        LiveGameHarness.Player red = until(p -> (p == red()) && p.myTurn("movement"), 150);

        // Infantry standing in a known minefield can clear it, with the Java dialog's numbers; a 'Mek can't.
        JsonNode platoon = red.request("{\"type\":\"moveOptions\",\"unitId\":" + PLATOON + "}");
        assertEquals("[{\"type\":\"conventional\",\"density\":10,\"clearOn\":10,\"accidentOn\":5}]",
              platoon.get("clearable").toString(), platoon.toString());
        JsonNode rifleman = red.request("{\"type\":\"moveOptions\",\"unitId\":" + RED_UNIT + "}");
        assertEquals(0, rifleman.get("clearable").size());
        JsonNode cannot = red.request("{\"type\":\"move\",\"unitId\":" + RED_UNIT + ",\"clearMinefield\":\"conventional\"}");
        assertEquals("bad-request", cannot.get("code").asText(), cannot.toString());

        Compute.setRNG(new Sixes());
        JsonNode clear = red.request("{\"type\":\"move\",\"unitId\":" + PLATOON + ",\"clearMinefield\":\"conventional\"}");
        assertTrue(clear.get("sent").asBoolean(), clear.toString());
        awaitServer(g -> g.getEntity(PLATOON).isClearingMinefield(), "the platoon clearing its minefield");

        // The Rifleman steps forward into Blue's minefield: it goes off (an alert), and Red now knows of it.
        LiveGameHarness.Player again = until(p -> (p == red()) && p.myTurn("movement")
              && !PlayActionsLiveTest.unit(p.state, RED_UNIT).get("done").asBoolean(), 90);
        JsonNode step = again.request("{\"type\":\"move\",\"unitId\":" + RED_UNIT + ",\"gear\":\"walk\","
              + "\"steps\":[\"forwards\"]}");
        assertTrue(step.get("sent").asBoolean(), step.toString());
        LiveGameHarness.Player hit = until(p -> (p == red()) && (p.state != null) && p.state.has("events")
              && hasEvent(p.state, "mine", RED_UNIT), 60);
        assertEquals(BLUE_SEEDED, PlayActionsLiveTest.unit(hit.state, RED_UNIT).get("pos"), "the Rifleman is in it");
        until(p -> (p == red()) && (mineAt(p.state, BLUE_SEEDED, "conventional") != null), 30);
        assertEquals(blue().playerId, mineAt(red().state, BLUE_SEEDED, "conventional").get("ownerId").asInt(),
              "revealed by the detonation: Blue's minefield");

        // The clearing is resolved after the firing phase: cleared (both dice sixes), gone from the board.
        LiveGameHarness.Player cleared = until(p -> (p == red()) && hasEvent(p.state, "mine-cleared", null), 120);
        Compute.setRNG(MMRandom.R_DEFAULT);
        awaitServer(g -> g.getMinefields(new Coords(9, 5)).isEmpty(), "the platoon's minefield cleared");
        until(p -> (p == red()) && (mineAt(p.state, RED_SEEDED, "conventional") == null), 30);
        assertNotNull(cleared.state);
    }

    private static boolean hasEvent(JsonNode state, String kind, Integer unitId) {
        if ((state == null) || !state.has("events")) {
            return false;
        }
        for (JsonNode e : state.get("events")) {
            if (kind.equals(e.get("kind").asText()) && ((unitId == null) || (e.get("unitId").asInt(-1) == unitId))) {
                return true;
            }
        }
        return false;
    }
}
