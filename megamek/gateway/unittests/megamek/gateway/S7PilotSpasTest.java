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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.util.List;

import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Crew;
import megamek.common.units.Entity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The manager's {@code s7.scenario-input/2} sample bout (its generator's output) loaded the way the gateway loads a
 * campaign bout: the pilot line, then the SPAs, on each side's crew, and the fusion game options on. The checks read
 * the engine's own answers (its range modifiers, its ability lookups), so they prove the abilities are live, not just
 * stored.
 */
class S7PilotSpasTest {

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    private static Game loaded(S7ScenarioInput input) throws Exception {
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_V2_MMS);
        S7PilotLine.apply(game, input);
        S7PilotSpas.apply(game, input);
        return game;
    }

    @Test
    void appliesEachSidesSpasToItsCrew() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(S7ScenarioInputTest.SAMPLE_V2_INPUT);
        Game fresh = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_V2_MMS);
        assertFalse(fresh.getEntity(101).hasAbility(OptionsConstants.GUNNERY_SNIPER));
        assertEquals(2, fresh.getEntity(101).getMediumRangeModifier());

        S7PilotLine.apply(fresh, input);
        List<String> log = S7PilotSpas.apply(fresh, input);
        assertEquals(3, log.size());
        assertTrue(log.get(1).contains("sniper"), log.get(1));
        assertTrue(log.get(1).contains("human_tro=Mek"), log.get(1));

        Entity wolverine = fresh.getEntity(101);
        // Kai (Marksman / Recon-Pilot): Sniper halves the range modifiers, in the engine's own to-hit numbers.
        assertTrue(wolverine.hasAbility(OptionsConstants.GUNNERY_SNIPER));
        assertEquals(1, wolverine.getMediumRangeModifier());
        assertEquals(2, wolverine.getLongRangeModifier());
        assertTrue(wolverine.hasAbility(OptionsConstants.MISC_HUMAN_TRO, Crew.HUMAN_TRO_MEK));
        assertTrue(wolverine.hasAbility(OptionsConstants.PILOT_HOT_DOG));
        assertTrue(wolverine.hasAbility(OptionsConstants.ATOW_COMBAT_SENSE));
        assertTrue(wolverine.hasAbility(OptionsConstants.MISC_EAGLE_EYES));
        assertFalse(wolverine.hasAbility(OptionsConstants.PILOT_MELEE_SPECIALIST));

        Entity shadowHawk = fresh.getEntity(201);
        // Dex (Gladiator): the melee pair, and no Sniper.
        assertTrue(shadowHawk.hasAbility(OptionsConstants.PILOT_MELEE_SPECIALIST));
        assertTrue(shadowHawk.hasAbility(OptionsConstants.PILOT_MELEE_MASTER));
        assertEquals(1, shadowHawk.modifyPhysicalDamageForMeleeSpecialist());
        assertFalse(shadowHawk.hasAbility(OptionsConstants.GUNNERY_SNIPER));
        assertEquals(2, shadowHawk.getMediumRangeModifier());
    }

    @Test
    void turnsOnTheFusionGameOptions() throws Exception {
        Game game = loaded(S7ScenarioInput.read(S7ScenarioInputTest.SAMPLE_V2_INPUT));
        for (String option : S7PilotSpas.GAME_OPTIONS) {
            assertTrue(game.getOptions().booleanOption(option), option);
        }
        assertTrue(S7PilotSpas.GAME_OPTIONS.containsAll(List.of(OptionsConstants.RPG_PILOT_ADVANTAGES,
              OptionsConstants.RPG_RPG_GUNNERY, OptionsConstants.RPG_ARTILLERY_SKILL,
              OptionsConstants.RPG_COMMAND_INIT)));
        // the pilot line underneath is unchanged by the SPAs: Kai 3/4 with +1 wound penalty, Edge 2
        Crew kai = game.getEntity(101).getCrew();
        assertEquals(4, kai.getGunnery());
        assertEquals(5, kai.getPiloting());
        assertEquals(4, kai.getGunneryL());
        assertEquals(4, kai.getArtillery());
        assertEquals(2, kai.getOptions().intOption(OptionsConstants.EDGE));
        assertEquals(1, kai.getToughness(0));
        assertEquals(1, kai.getInitBonus());
    }

    @Test
    void aVersion1BoutIsUntouched() throws Exception {
        S7ScenarioInput input = S7ScenarioInput.read(S7ScenarioInputTest.SAMPLE_INPUT);
        Game game = S7ScenarioInputTest.loadGame(S7ScenarioInputTest.SAMPLE_MMS);
        S7PilotLine.apply(game, input);
        assertEquals(List.of(), S7PilotSpas.apply(game, input));
        assertFalse(game.getOptions().booleanOption(OptionsConstants.RPG_PILOT_ADVANTAGES));
        assertFalse(game.getOptions().booleanOption(OptionsConstants.RPG_RPG_GUNNERY));
        assertFalse(game.getEntity(101).hasAbility(OptionsConstants.GUNNERY_SNIPER));
    }

    @Test
    void skipsUnknownAbilitiesAndNeverTouchesEdge() throws Exception {
        String json = Files.readString(S7ScenarioInputTest.SAMPLE_V2_INPUT.toPath())
              .replace("\"id\": \"eagle_eyes\"", "\"id\": \"no_such_ability\"")
              .replace("\"id\": \"hot_dog\"", "\"id\": \"edge\"")
              .replace("\"id\": \"atow_combat_sense\"", "\"id\": \"vdni\"");
        Game game = loaded(S7ScenarioInput.parse(json));
        Entity wolverine = game.getEntity(101);
        // the rest still apply
        assertTrue(wolverine.hasAbility(OptionsConstants.GUNNERY_SNIPER));
        // "edge" is the pilot line's (an Edge-group option, not a pilot ability): still Kai's 2
        assertEquals(2, wolverine.getCrew().getOptions().intOption(OptionsConstants.EDGE));
        // an implant is not a pilot special ability either
        assertFalse(wolverine.hasAbility("vdni"));
        assertFalse(wolverine.hasAbility(OptionsConstants.PILOT_HOT_DOG));
    }

    @Test
    void aChoiceAbilityWithoutAChoiceIsSkipped() throws Exception {
        String json = Files.readString(S7ScenarioInputTest.SAMPLE_V2_INPUT.toPath())
              .replace("\"choice\": \"Mek\"", "\"choice\": null");
        Game game = loaded(S7ScenarioInput.parse(json));
        assertFalse(game.getEntity(101).hasAbility(OptionsConstants.MISC_HUMAN_TRO, Crew.HUMAN_TRO_MEK));
        assertTrue(game.getEntity(101).hasAbility(OptionsConstants.GUNNERY_SNIPER));
    }
}
