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

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import megamek.common.board.Coords;
import megamek.gateway.LiveGameHarness.Player;

/**
 * A "human" in a browser seat, for live tests: it plays its one unit only through the gateway's seat commands, as a
 * person in the web client would - deploy where the engine allows (facing the middle), walk towards the nearest
 * enemy, fire everything that can hit it, punch or kick when it can, Done in report phases. The engine judges every
 * order. Counts what it sent.
 */
final class SeatPilot {
    final String faction;
    final Player seat;
    int deployments;
    int moves;
    int volleys;
    int physicals;
    int passes;
    /** Times the seat's view stood still in a report phase and it pressed Done again (as a person would). */
    int nudges;
    private long lastSeq = -1;
    private long lastChange = System.currentTimeMillis();
    static final long IDLE_MILLIS = 6_000;

    SeatPilot(String faction, Player seat) {
        this.faction = faction;
        this.seat = seat;
    }

    int orders() {
        return deployments + moves + volleys + physicals + passes;
    }

    /** One look at the seat's feed, and its order if it is this seat's turn. */
    void step() throws Exception {
        seat.pump(80);
        seat.acknowledgeIfNeeded();
        JsonNode state = seat.state;
        if (state == null) {
            return;
        }
        String phase = state.path("phase").asText();
        long now = System.currentTimeMillis();
        if (state.path("seq").asLong() != lastSeq) {
            lastSeq = state.path("seq").asLong();
            lastChange = now;
        } else if ((now - lastChange > IDLE_MILLIS) && !LiveGameHarness.isTurnPhaseName(phase)
              && !"victory".equals(phase) && !"lounge".equals(phase)) {
            // Nothing new for a while in a report phase: ask for the latest view and press Done again.
            seat.browser.send("{\"type\":\"resync\"}");
            JsonNode ack = seat.request("{\"type\":\"done\"}");
            assertTrue(ack.path("sent").asBoolean(), faction + ": " + ack);
            nudges++;
            lastChange = now;
            return;
        }
        if (!LiveGameHarness.isTurnPhaseName(phase) || (state.path("activePlayerId").asInt(-1) != seat.playerId)
              || !LiveGameHarness.hasUnit(state, seat.unitId)) {
            return;
        }
        JsonNode me = unit(state, seat.unitId);
        boolean deployed = me.get("deployed").asBoolean();
        if ("deployment".equals(phase) || ("movement".equals(phase) && !deployed)) {
            deploy("movement".equals(phase));
        } else if ("movement".equals(phase)) {
            moveTowards(me);
        } else if ("firing".equals(phase)) {
            fire();
        } else if ("physical".equals(phase)) {
            physical();
        } else {
            passes += sent(seat.request("{\"type\":\"pass\",\"unitId\":" + seat.unitId + "}"));
        }
    }

    private void deploy(boolean walkOn) throws Exception {
        JsonNode options = seat.request("{\"type\":\"deployOptions\",\"unitId\":" + seat.unitId + "}");
        JsonNode hexes = options.get("hexes");
        assertTrue((hexes != null) && (hexes.size() > 0), faction + ": nowhere to deploy: " + options);
        Coords middle = middle();
        JsonNode at = hexes.get(0);
        for (JsonNode hex : hexes) {
            if (coords(hex).distance(middle) < coords(at).distance(middle)) {
                at = hex;
            }
        }
        int facing = coords(at).direction(middle);
        String request = walkOn
              ? "{\"type\":\"move\",\"unitId\":" + seat.unitId + ",\"deployAt\":" + at + ",\"deployFacing\":" + facing
                    + "}"
              : "{\"type\":\"deploy\",\"unitId\":" + seat.unitId + ",\"at\":" + at + ",\"facing\":" + facing + "}";
        deployments += sent(seat.request(request));
    }

    private void moveTowards(JsonNode me) throws Exception {
        JsonNode enemy = nearestEnemy();
        if ((enemy == null) || me.get("pos").isNull()) {
            moves += sent(seat.request("{\"type\":\"move\",\"unitId\":" + seat.unitId + "}"));
            return;
        }
        Coords target = coords(enemy.get("pos"));
        JsonNode envelope = seat.request("{\"type\":\"moveOptions\",\"unitId\":" + seat.unitId + ",\"gear\":\"walk\"}");
        JsonNode best = null;
        int bestDistance = coords(me.get("pos")).distance(target);
        for (JsonNode hex : envelope.path("hexes")) {
            int d = coords(hex).distance(target);
            if ((d >= 1) && (d < bestDistance)) {
                best = hex;
                bestDistance = d;
            }
        }
        if (best == null) {
            int facing = coords(me.get("pos")).direction(target);
            moves += sent(seat.request("{\"type\":\"move\",\"unitId\":" + seat.unitId + ",\"facing\":" + facing + "}"));
            return;
        }
        Coords to = coords(best);
        String where = "{\"x\":" + to.getX() + ",\"y\":" + to.getY() + "}";
        int facing = to.direction(target);
        JsonNode plan = seat.request("{\"type\":\"planMove\",\"unitId\":" + seat.unitId + ",\"to\":" + where
              + ",\"facing\":" + facing + ",\"gear\":\"walk\"}");
        moves += sent(seat.request(plan.path("legal").asBoolean()
              ? "{\"type\":\"move\",\"unitId\":" + seat.unitId + ",\"to\":" + where + ",\"facing\":" + facing
                    + ",\"gear\":\"walk\"}"
              : "{\"type\":\"move\",\"unitId\":" + seat.unitId + ",\"to\":" + where + ",\"gear\":\"walk\"}"));
    }

    private void fire() throws Exception {
        JsonNode enemy = nearestEnemy();
        if (enemy == null) {
            volleys += sent(seat.request("{\"type\":\"fire\",\"unitId\":" + seat.unitId + ",\"weaponIds\":[]}"));
            return;
        }
        int target = enemy.get("id").asInt();
        JsonNode plan = seat.request("{\"type\":\"planAttack\",\"unitId\":" + seat.unitId + ",\"targetId\":" + target
              + "}");
        List<Integer> ids = new ArrayList<>();
        for (JsonNode w : plan.path("weapons")) {
            if (w.path("canFire").asBoolean() && !w.path("toHit").isNull()) {
                ids.add(w.get("weaponId").asInt());
            }
        }
        volleys += sent(seat.request("{\"type\":\"fire\",\"unitId\":" + seat.unitId + ",\"targetId\":" + target
              + ",\"weaponIds\":" + ids + "}"));
    }

    private void physical() throws Exception {
        JsonNode enemy = nearestEnemy();
        if (enemy != null) {
            int target = enemy.get("id").asInt();
            JsonNode plan = seat.request("{\"type\":\"planPhysical\",\"unitId\":" + seat.unitId + ",\"targetId\":"
                  + target + "}");
            JsonNode best = null;
            for (JsonNode o : plan.path("options")) {
                if (!o.path("toHit").isNull() && ((best == null) || (o.get("toHit").asInt() < best.get("toHit").asInt()))) {
                    best = o;
                }
            }
            if (best != null) {
                physicals += sent(seat.request("{\"type\":\"physical\",\"unitId\":" + seat.unitId + ",\"targetId\":"
                      + target + ",\"attack\":\"" + best.get("attack").asText() + "\"}"));
                return;
            }
        }
        passes += sent(seat.request("{\"type\":\"pass\",\"unitId\":" + seat.unitId + "}"));
    }

    /** The nearest standing enemy this seat can see (another team's, or anyone's on team 0). */
    private JsonNode nearestEnemy() {
        JsonNode state = seat.state;
        JsonNode me = unit(state, seat.unitId);
        int myTeam = team(state, seat.playerId);
        JsonNode best = null;
        for (JsonNode u : state.get("units")) {
            if ((u.get("id").asInt() == seat.unitId) || u.get("pos").isNull() || u.get("destroyed").asBoolean()
                  || u.get("removed").asBoolean()) {
                continue;
            }
            int team = team(state, u.get("ownerId").asInt());
            if ((team != 0) && (team == myTeam)) {
                continue;
            }
            if ((best == null) || (me.get("pos").isNull()) || (coords(u.get("pos")).distance(coords(me.get("pos")))
                  < coords(best.get("pos")).distance(coords(me.get("pos"))))) {
                best = u;
            }
        }
        return best;
    }

    private Coords middle() {
        JsonNode board = seat.state.get("boards").get(0);
        return new Coords(board.get("width").asInt() / 2, board.get("height").asInt() / 2);
    }

    private static int team(JsonNode state, int playerId) {
        for (JsonNode p : state.get("players")) {
            if (p.get("id").asInt() == playerId) {
                return p.get("team").asInt();
            }
        }
        return -1;
    }

    static JsonNode unit(JsonNode state, int id) {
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

    /** An order the engine received (refusals and illegal paths are the engine's to judge). */
    private int sent(JsonNode ack) {
        assertTrue(ack.path("sent").asBoolean(), faction + ": " + ack);
        return 1;
    }
}
