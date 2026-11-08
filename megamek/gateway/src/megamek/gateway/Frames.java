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
 * full snapshot without hexes, see {@link ViewModelBuilder}), {@code error} and {@code pong}.
 */
public final class Frames {

    /** Protocol identifier sent in the hello frame; bump when the frame shapes change incompatibly. */
    public static final String PROTOCOL = "mm-spectator/0.2";

    static final ObjectMapper MAPPER = new ObjectMapper().disable(SerializationFeature.FAIL_ON_EMPTY_BEANS);

    private Frames() {}

    public static String hello(int spectatorId, boolean gameAttached) {
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "hello");
        frame.put("protocol", PROTOCOL);
        frame.put("server", "MegaMek " + SuiteConstants.VERSION);
        frame.put("spectatorId", spectatorId);
        frame.put("role", "spectator");
        frame.put("readOnly", true);
        frame.put("gameAttached", gameAttached);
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
