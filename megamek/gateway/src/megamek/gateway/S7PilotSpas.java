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
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import megamek.common.game.Game;
import megamek.common.options.IOption;
import megamek.common.options.IOptionGroup;
import megamek.common.options.OptionsConstants;
import megamek.common.options.PilotOptions;
import megamek.common.units.Crew;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * Applies a campaign bout's Special Pilot Abilities ({@code s7.scenario-input/2}'s {@code spas}) to each side's
 * crew, after {@link S7PilotLine} has applied the pilot line, and turns on the game options the fusion game runs
 * with ({@link #GAME_OPTIONS}). The campaign manager decides which abilities a pilot has (its class features and
 * feats, mapped to MegaMek's SPA names); the engine stays the rules authority and resolves them as it would for a
 * crew given the same abilities in a lobby.
 *
 * <ul>
 *   <li>Only the engine's pilot special abilities (the {@link PilotOptions#LVL3_ADVANTAGES} group) are applied, so
 *   an SPA list can never reach Edge (the pilot line's), implants or anything else on the crew.</li>
 *   <li>An on/off ability is turned on at any level; a choice ability takes its {@code choice}; a number-valued one
 *   takes its {@code level}.</li>
 *   <li>An ability this engine doesn't know, or one outside that group, or a choice ability without a choice, is
 *   skipped with a warning rather than failing the bout: the contract is shared with a separately released program,
 *   and a newer manager may name an ability an older engine lacks.</li>
 * </ul>
 *
 * <p>A {@code /1} document has no SPAs and changes nothing here: its bouts run exactly as before, without the
 * extra game options.</p>
 */
public final class S7PilotSpas {
    private static final MMLogger LOGGER = MMLogger.create(S7PilotSpas.class);

    /**
     * The MegaMek Integration module's recommended option set for a fusion game: pilot special abilities, Edge,
     * Toughness bonus, RPG gunnery skills, a separate artillery skill, individual initiative and commander
     * initiative. (Fatigue, PSR fumbles and pilot implants stay off.) Edge, Toughness and individual initiative are
     * also among {@link S7PilotLine#GAME_OPTIONS}.
     */
    static final List<String> GAME_OPTIONS = List.of(OptionsConstants.RPG_PILOT_ADVANTAGES, OptionsConstants.EDGE,
          OptionsConstants.RPG_TOUGHNESS, OptionsConstants.RPG_RPG_GUNNERY, OptionsConstants.RPG_ARTILLERY_SKILL,
          OptionsConstants.RPG_INDIVIDUAL_INITIATIVE, OptionsConstants.RPG_COMMAND_INIT);

    private S7PilotSpas() {}

    /**
     * @return what was applied, one line for the game options and one per side (for the log); nothing for a
     *       {@code /1} document
     * @throws IllegalArgumentException when a side's unit is not in the game
     */
    public static List<String> apply(Game game, S7ScenarioInput input) {
        List<String> applied = new ArrayList<>();
        if (input.isV1()) {
            return applied;
        }
        List<String> turnedOn = new ArrayList<>();
        for (String option : GAME_OPTIONS) {
            IOption gameOption = game.getOptions().getOption(option);
            if (gameOption != null) {
                gameOption.setValue(true);
                turnedOn.add(option);
            }
        }
        applied.add("game options " + String.join(", ", turnedOn));
        for (S7ScenarioInput.Seat seat : input.seats()) {
            String name = seat.label();
            S7ScenarioInput.Combatant side = seat.combatant();
            Entity entity = game.getEntity(side.unit().externalId());
            if ((entity == null) || (entity.getCrew() == null)) {
                throw new IllegalArgumentException("Side " + name.toUpperCase() + "'s unit " + side.unit().externalId()
                      + " (" + side.unit().fullname() + ") is not in the scenario or has no crew");
            }
            applied.add(applyTo(entity.getCrew(), side.pilot().spas(), name, entity));
        }
        return applied;
    }

    static String applyTo(Crew crew, List<S7ScenarioInput.Spa> spas, String side, Entity entity) {
        // With the separate artillery skill on, artillery uses its own number: the pilot line's gunnery, as the
        // other RPG gunnery numbers already are.
        for (int pos = 0; pos < crew.getSlotCount(); pos++) {
            crew.setArtillery(crew.getGunnery(pos), pos);
        }
        Set<String> abilities = pilotAbilities(crew);
        List<String> done = new ArrayList<>();
        for (S7ScenarioInput.Spa spa : spas) {
            IOption option = abilities.contains(spa.id()) ? crew.getOptions().getOption(spa.id()) : null;
            if (option == null) {
                LOGGER.warn("Side {} unit {}: skipping SPA '{}', not a pilot special ability this engine knows",
                      side.toUpperCase(), entity.getId(), spa.id());
                continue;
            }
            switch (option.getType()) {
                case IOption.BOOLEAN -> {
                    option.setValue(true);
                    done.add(spa.id());
                }
                case IOption.CHOICE, IOption.STRING -> {
                    if (spa.choice() == null) {
                        LOGGER.warn("Side {} unit {}: skipping SPA '{}', it needs a choice", side.toUpperCase(),
                              entity.getId(), spa.id());
                        continue;
                    }
                    option.setValue(spa.choice());
                    done.add(spa.id() + "=" + spa.choice());
                }
                case IOption.INTEGER -> {
                    option.setValue(spa.level());
                    done.add(spa.id() + "=" + spa.level());
                }
                default -> LOGGER.warn("Side {} unit {}: skipping SPA '{}', an option type this gateway doesn't set",
                      side.toUpperCase(), entity.getId(), spa.id());
            }
        }
        return String.format("side %s unit %d (%s): %s", side.toUpperCase(), entity.getId(), crew.getName(),
              done.isEmpty() ? "no SPAs" : String.join(", ", done));
    }

    /** The names of the engine's pilot special abilities: the crew options in the advantages group. */
    static Set<String> pilotAbilities(Crew crew) {
        Set<String> names = new HashSet<>();
        for (Enumeration<IOptionGroup> groups = crew.getOptions().getGroups(); groups.hasMoreElements(); ) {
            IOptionGroup group = groups.nextElement();
            if (PilotOptions.LVL3_ADVANTAGES.equalsIgnoreCase(group.getKey())) {
                for (Enumeration<IOption> options = group.getOptions(); options.hasMoreElements(); ) {
                    names.add(options.nextElement().getName());
                }
            }
        }
        return names;
    }
}
