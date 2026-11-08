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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import megamek.logging.MMLogger;

/**
 * Entry point of the server-only build: starts the web gateway (and, from milestone 4 on, a dedicated server).
 *
 * <pre>
 *   --ws-port N     gateway HTTP/WebSocket port (default 8080)
 *   --ws-host H     gateway bind address (default 0.0.0.0)
 *   --demo          publish a hardcoded fake state frame (transport test, no engine game)
 * </pre>
 */
public final class GatewayMain {
    private static final MMLogger LOGGER = MMLogger.create(GatewayMain.class);

    private GatewayMain() {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        int wsPort = GatewayServer.DEFAULT_PORT;
        String wsHost = "0.0.0.0";
        boolean demo = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--ws-port" -> wsPort = Integer.parseInt(args[++i]);
                case "--ws-host" -> wsHost = args[++i];
                case "--demo" -> demo = true;
                default -> LOGGER.warn("Ignoring unknown argument {}", args[i]);
            }
        }

        GatewayServer gateway = new GatewayServer(wsHost, wsPort).start();
        Runtime.getRuntime().addShutdownHook(new Thread(gateway::close, "Gateway shutdown"));
        if (demo) {
            gateway.publishSnapshot(Frames.toJson(fakeState()));
        }
        Thread.currentThread().join();
    }

    /** SPIKE: a hardcoded state frame in the target shape, used only to prove the transport. */
    static Map<String, Object> fakeState() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("type", "state");
        state.put("gameId", "fake");
        state.put("phase", "movement");
        state.put("round", 1);
        state.put("activePlayer", "Alice");
        List<Map<String, Object>> hexes = new ArrayList<>();
        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 16; x++) {
                hexes.add(Map.of("x", x, "y", y, "elevation", (x + y) % 3 == 0 ? 1 : 0,
                      "terrain", (x * y) % 7 == 3 ? List.of("woods:1") : List.of()));
            }
        }
        state.put("board", Map.of("width", 16, "height", 17, "hexes", hexes));
        state.put("units", List.of(
              Map.of("id", 1, "name", "Rifleman RFL-3N", "owner", "Alice", "pos", Map.of("x", 4, "y", 12),
                    "facing", 0, "armorRemaining", 84, "armorMax", 112, "internalRemaining", 60, "internalMax", 60,
                    "heat", 6),
              Map.of("id", 2, "name", "Marauder MAD-3R", "owner", "Bob", "pos", Map.of("x", 10, "y", 3),
                    "facing", 3, "armorRemaining", 184, "armorMax", 184, "internalRemaining", 115,
                    "internalMax", 115, "heat", 0)));
        state.put("log", List.of(Map.of("round", 1, "text", "Fake frame: transport check")));
        return state;
    }
}
