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

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import megamek.SuiteConstants;

/**
 * Builds the JSON frames of the spectator protocol. Every frame is a JSON object with a {@code type} field:
 * {@code hello} (sent once on connect), {@code board} (all maps, on connect and when a map changes), {@code state} (a
 * full snapshot without hexes, see {@link ViewModelBuilder}), {@code joined} / {@code left} (seat changes),
 * {@code conceded} (the seat's player gave up the game), {@code error} and {@code pong}.
 */
public final class Frames {

    /** Protocol identifier sent in the hello frame; bump when the frame shapes change incompatibly. */
    public static final String PROTOCOL = "mm-spectator/0.10";

    static final ObjectMapper MAPPER = new ObjectMapper().disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    private Frames() {}

    /**
     * @param spectators whether this connection gets the omniscient spectator feed until it takes a seat
     * @param seats      whether players can take seats ({@code join})
     * @param seatKey    whether taking a seat needs the gateway's seat key
     * @param unitArt    whether units carry MegaMek icons; the client must then show the art's attribution
     *                   ({@link UnitArt#CREDITS_PATH})
     */
    public static String hello(int connectionId, boolean gameAttached, boolean spectators, boolean seats,
          boolean seatKey, boolean unitArt) {
        return hello(connectionId, gameAttached, spectators, seats, seatKey, unitArt, false, false);
    }

    /**
     * 0.10: {@code seatTokens} - this bout's seats open only with their join links (a join token); {@code watchToken}
     * - watching needs the bout's watch link (a spectator token), so {@code spectators} is false without one.
     */
    public static String hello(int connectionId, boolean gameAttached, boolean spectators, boolean seats,
          boolean seatKey, boolean unitArt, boolean seatTokens, boolean watchToken) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "hello");
        frame.put("protocol", PROTOCOL);
        frame.put("server", "MegaMek " + SuiteConstants.VERSION);
        frame.put("connectionId", connectionId);
        frame.put("role", spectators ? "spectator" : "none");
        frame.put("gameAttached", gameAttached);
        frame.put("spectators", spectators);
        frame.put("seats", seats);
        frame.put("seatKey", seatKey);
        frame.put("unitArt", unitArt);
        frame.put("seatTokens", seatTokens);
        frame.put("watchToken", watchToken);
        return toJson(frame);
    }

    /** The connection now plays (and sees what the server shows) this player; the token resumes the seat later. */
    public static String joined(int playerId, String playerName, String token) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "joined");
        frame.put("playerId", playerId);
        frame.put("playerName", playerName);
        frame.put("token", token);
        return toJson(frame);
    }

    /** The connection gave its seat back and is a spectator again (if spectators are allowed). */
    public static String left(int playerId) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "left");
        frame.put("playerId", playerId);
        return toJson(frame);
    }

    /**
     * The connection's player conceded (0.7): their opponent's victory is forced, and the game ends as soon as the
     * engine reaches its victory phase. The connection keeps its seat until it leaves.
     */
    public static String conceded(int playerId) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "conceded");
        frame.put("playerId", playerId);
        return toJson(frame);
    }

    public static String error(String code, String message) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "error");
        frame.put("code", code);
        frame.put("message", message);
        return toJson(frame);
    }

    public static String pong() {
        return "{\"type\":\"pong\"}";
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            // Only reachable for a value Jackson cannot represent at all; report it as a frame rather than throwing
            // into the game thread.
            return "{\"type\":\"error\",\"code\":\"serialization\",\"message\":\"" + e.getOriginalMessage()
                  .replace("\"", "'") + "\"}";
        }
    }
}
