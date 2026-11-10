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
import java.util.List;

import megamek.common.game.Game;
import megamek.common.options.IOption;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Crew;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;

/**
 * Applies the pilot-line values an MMS v2 scenario cannot carry, from the campaign manager's
 * {@link S7ScenarioInput}, to the crew of each side's unit (the entity whose id is the side's
 * {@code unit.externalId}). Runs on a freshly loaded game, before the server publishes it.
 *
 * <ul>
 *   <li><b>edge</b>: the crew's Edge points (the pilot option {@code edge}); the game option {@code edge} is turned
 *   on so the engine spends them.</li>
 *   <li><b>toughness</b>: the crew's toughness, used by consciousness rolls with the game option {@code toughness}
 *   (turned on).</li>
 *   <li><b>initiativeModifier</b>: the crew's initiative bonus. The engine adds a crew's own bonus only under
 *   individual initiative, so that option is turned on (in a one-unit-per-side duel it changes nothing else).</li>
 *   <li><b>woundPenalty</b>: +N to the pilot's BattleTech targets, i.e. +N to the gunnery and piloting skills (the
 *   engine's targets are the skill plus modifiers), capped at the engine's worst skill. A penalty at or above
 *   {@link #UNCONSCIOUS_WOUND_PENALTY} is not a modifier: the pilot is down (the manager's Critical wound tier) and
 *   starts the bout unconscious, which the engine then resolves as it does any knocked-out pilot.</li>
 * </ul>
 *
 * <p>It also turns on the engine's "ejected pilots flee" option (see {@link #GAME_OPTIONS}). The engine stays the
 * rules authority: these are only the crew values and game options a lobby could set.</p>
 */
public final class S7PilotLine {
    private static final MMLogger LOGGER = MMLogger.create(S7PilotLine.class);

    /**
     * The unconsciousness threshold: the canon wound track adds at most +2 (Wounded); anything beyond is Critical,
     * "down but not dead", which the manager exports as this value.
     */
    public static final int UNCONSCIOUS_WOUND_PENALTY = 3;

    /**
     * The game options a campaign bout turns on: the three the pilot line needs, and the arena's ejection rule. An
     * ejected MekWarrior leaves the field (the engine's "ejected pilots flee"): in a Solaris duel ejecting concedes
     * the bout, while a pilot left on the map keeps their side in the game, which can stall it until the turn limit
     * (seen in the first real bouts), and later hits on the pilot would not reach the result.
     */
    static final List<String> GAME_OPTIONS = List.of(OptionsConstants.EDGE, OptionsConstants.RPG_TOUGHNESS,
          OptionsConstants.RPG_INDIVIDUAL_INITIATIVE, OptionsConstants.ADVANCED_GROUND_MOVEMENT_EJECTED_PILOTS_FLEE);

    private S7PilotLine() {}

    /**
     * @return one line per side describing what was applied (for the log)
     * @throws IllegalArgumentException when a side's unit is not in the game
     */
    public static List<String> apply(Game game, S7ScenarioInput input) {
        List<String> applied = new ArrayList<>();
        for (String option : GAME_OPTIONS) {
            IOption gameOption = game.getOptions().getOption(option);
            if (gameOption != null) {
                gameOption.setValue(true);
            }
        }
        for (S7ScenarioInput.Seat seat : input.seats()) {
            String name = seat.label();
            S7ScenarioInput.Combatant side = seat.combatant();
            Entity entity = game.getEntity(side.unit().externalId());
            if (entity == null) {
                throw new IllegalArgumentException("Side " + name.toUpperCase() + "'s unit " + side.unit().externalId()
                      + " (" + side.unit().fullname() + ") is not in the scenario");
            }
            if (!side.unit().fullname().equals(entity.getShortNameRaw())) {
                LOGGER.warn("Side {} unit {} is '{}' in the game but '{}' in the scenario input", name,
                      entity.getId(), entity.getShortNameRaw(), side.unit().fullname());
            }
            Crew crew = entity.getCrew();
            if (crew == null) {
                throw new IllegalArgumentException("Side " + name.toUpperCase() + "'s unit " + entity.getId()
                      + " has no crew");
            }
            applied.add(applyTo(crew, side.pilot(), name, entity));
        }
        return applied;
    }

    static String applyTo(Crew crew, S7ScenarioInput.Pilot pilot, String side, Entity entity) {
        IOption edge = crew.getOptions().getOption(OptionsConstants.EDGE);
        if (edge != null) {
            edge.setValue(Math.max(0, pilot.edge()));
        }
        crew.setInitBonus(pilot.initiativeModifier());
        boolean down = pilot.woundPenalty() >= UNCONSCIOUS_WOUND_PENALTY;
        int penalty = down ? 0 : Math.max(0, pilot.woundPenalty());
        // The document is the pilot line's source: its gunnery, piloting and hits win over the MMS crew block (the
        // same numbers for a generated scenario), then the wound penalty goes on top.
        int gunnery = worse(pilot.gunnery(), penalty);
        int piloting = worse(pilot.piloting(), penalty);
        for (int pos = 0; pos < crew.getSlotCount(); pos++) {
            crew.setToughness(pilot.toughness(), pos);
            crew.setGunnery(gunnery, pos);
            crew.setGunneryL(gunnery, pos);
            crew.setGunneryM(gunnery, pos);
            crew.setGunneryB(gunnery, pos);
            crew.setPiloting(piloting, pos);
            crew.setHits(Math.clamp(pilot.hits(), 0, Crew.DEATH - 1), pos);
        }
        if (down) {
            crew.setUnconscious(true);
        }
        return String.format("side %s unit %d (%s): edge %d, toughness %d, initiative %+d, %s; gunnery %d, piloting %d",
              side.toUpperCase(), entity.getId(), crew.getName(), Math.max(0, pilot.edge()), pilot.toughness(),
              pilot.initiativeModifier(),
              down ? "down (starts unconscious)" : ("wound penalty +" + penalty), crew.getGunnery(),
              crew.getPiloting());
    }

    private static int worse(int skill, int penalty) {
        return Math.clamp(skill + penalty, 0, Crew.MAX_SKILL);
    }
}
