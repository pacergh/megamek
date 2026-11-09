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

import java.io.File;
import java.io.IOException;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import megamek.common.Player;
import megamek.common.board.Coords;
import megamek.common.equipment.Minefield;
import megamek.common.game.Game;
import megamek.logging.MMLogger;

/**
 * Minefields in a gateway-seeded MMS v2 scenario (0.9). The engine's v2 loader has none yet ({@code ScenarioV2}: "TODO
 * minefields"; only v1 scenarios give factions minefields to lay), so the gateway reads an optional top-level
 * {@code minefields:} block itself, which the engine's loader ignores:
 *
 * <pre>
 * minefields:
 *   - faction: Red Team
 *     toLay: { conventional: 1, vibrabomb: 1 }     # laid by the player in the minefield deployment phase
 *   - faction: Blue Team
 *     laid:                                        # already in place when the game starts
 *       - { type: conventional, at: [15, 11], density: 30 }
 *       - { type: vibrabomb, at: [9, 4], density: 20, setting: 60 }
 * </pre>
 *
 * <p>Positions are board numbers, as units' {@code at:}. Types are the wire's ({@code conventional},
 * {@code command-detonated}, {@code vibrabomb}, {@code active}, {@code inferno}, ...). A laid minefield is put in the
 * game as the server does for a deployed one (and a vibrabomb in its list) and made known to its owner's team, as
 * the server's minefield deployment does; nobody else knows of it until the engine reveals it. Nothing here is a rule:
 * the engine resolves the minefields like any other.</p>
 */
final class ScenarioMinefields {
    private static final MMLogger LOGGER = MMLogger.create(ScenarioMinefields.class);
    private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

    private ScenarioMinefields() {}

    /** Seeds the scenario's minefields into a freshly created game (before the server has it); none if the block is absent. */
    static int seed(File scenario, Game game) throws IOException {
        JsonNode root = YAML.readTree(scenario);
        JsonNode block = (root == null) ? null : root.get("minefields");
        if ((block == null) || !block.isArray()) {
            return 0;
        }
        int laid = 0;
        for (JsonNode entry : block) {
            String faction = entry.path("faction").asText("");
            Player player = game.getPlayersList().stream().filter(p -> p.getName().equals(faction)).findFirst()
                  .orElseThrow(() -> new IllegalArgumentException("minefields: no faction '" + faction + "'"));
            for (Map.Entry<String, JsonNode> allot : entry.path("toLay").properties()) {
                player.setMinefieldCount(type(allot.getKey()), allot.getValue().asInt());
            }
            for (JsonNode mine : entry.path("laid")) {
                JsonNode at = mine.path("at");
                Coords coords = new Coords(at.path(0).asInt() - 1, at.path(1).asInt() - 1);
                int type = type(mine.path("type").asText());
                Minefield mf = Minefield.createMinefield(coords, player.getId(), type, mine.path("density").asInt(20),
                      mine.path("setting").asInt(0));
                mf.setWeaponDelivered(false);
                game.addMinefield(mf);
                if (type == Minefield.TYPE_VIBRABOMB) {
                    game.addVibrabomb(mf);
                } else if (type == Minefield.TYPE_EMP) {
                    game.addEMPMine(mf);
                }
                for (Player teammate : game.getPlayersList()) {
                    if ((teammate == player)
                          || ((player.getTeam() != Player.TEAM_NONE) && (teammate.getTeam() == player.getTeam()))) {
                        teammate.addMinefield(mf);
                    }
                }
                laid++;
            }
        }
        LOGGER.info("Seeded {} minefield(s) from {}", laid, scenario.getName());
        return laid;
    }

    private static int type(String name) {
        int type = ViewModelBuilder.MINE_TYPES.indexOf(name);
        if (type < 0) {
            throw new IllegalArgumentException("minefields: unknown type '" + name + "'; one of "
                  + ViewModelBuilder.MINE_TYPES);
        }
        return type;
    }
}
