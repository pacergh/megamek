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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.Nullable;

/**
 * The Solaris VII campaign manager's {@code s7.scenario-input} document: the bout a generated MMS scenario belongs
 * to, and every combatant's full pilot line, including the values MMS v2 has no field for (edge, toughness,
 * initiative modifier, wound penalty). The manager's local orchestrator writes it as {@code scenario-input.json}
 * beside the {@code .mms}; the gateway applies those values to the loaded game ({@link S7PilotLine},
 * {@link S7PilotSpas}), puts it on the document's board and in its deployment zones, and reports
 * the bout's result ({@link S7BoutResult}).
 *
 * <p>Three versions load, into one model: sides, each with its combatants.</p>
 * <ul>
 *   <li>{@code /1} ({@link #CONTRACT_V1}): two sides, "a" and "b", of one unit each; no SPAs.</li>
 *   <li>{@code /2} ({@link #CONTRACT_V2}): {@code /1} plus each pilot's {@code spas}, applied by
 *   {@link S7PilotSpas}. Still two one-unit sides.</li>
 *   <li>{@code /3} ({@link #CONTRACT}): each side carries a list of {@code units}, each a combatant with its own MMS
 *   faction (= MegaMek player), unit and {@code /2} pilot line: two sides of 1-4 for a team bout, or 3-12 one-unit
 *   sides ("a" to "l") for a free-for-all. A side may name a {@code zone}, a deployment zone painted on the board,
 *   which wins over its edge. The document's {@code format} is the manager's fight format.</li>
 * </ul>
 * <p>Every field of an earlier version means the same in a later one. A {@code /1} or {@code /2} document reads as
 * two one-unit sides of format {@code one_v_one}, with no zone.</p>
 *
 * <p>This is the gateway's side of a JSON contract between two separate programs: the field names are the
 * contract's, and nothing of the manager's code is used here. A changed contract has a new version string, so an
 * unknown one is refused rather than guessed at.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record S7ScenarioInput(String contract, String boutId, String campaignId, String title, String board,
      @Nullable BoardTiles boardTiles, String format, List<Side> sides, String mms) {

    /** The current version: N units a side (team and free-for-all bouts). */
    public static final String CONTRACT = "s7.scenario-input/3";

    /** {@code /1} plus each pilot's {@code spas}; two one-unit sides. Still accepted. */
    public static final String CONTRACT_V2 = "s7.scenario-input/2";

    /** The first version, still accepted: two one-unit sides, no SPAs. */
    public static final String CONTRACT_V1 = "s7.scenario-input/1";

    /** The versions this gateway loads. */
    public static final Set<String> SUPPORTED = Set.of(CONTRACT_V1, CONTRACT_V2, CONTRACT);

    /** The file name the manager's local orchestrator gives the document, beside the scenario's {@code .mms}. */
    public static final String SIDECAR_NAME = "scenario-input.json";

    /** The format a {@code /1} or {@code /2} document reads as. */
    public static final String DUEL = "one_v_one";

    /** {@code /3}'s free-for-all format: every side is one combatant, everyone is everyone's enemy. */
    public static final String FFA = "ffa";

    /** {@code /3}'s formats: the manager's fight formats. */
    public static final Set<String> FORMATS = Set.of(DUEL, "two_v_two", "three_v_three", "four_v_four", FFA,
          "handicap", "relay");

    /** {@code /3}'s side ids, in order: two for a team bout, up to twelve for a free-for-all. */
    public static final List<String> SIDE_IDS = List.of("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l");

    /** Units a {@code /3} side may carry. */
    public static final int MAX_UNITS_PER_SIDE = 4;

    /** Sides a {@code /3} free-for-all may field. */
    public static final int MIN_FFA_SIDES = 3;

    /** The highest board deployment zone a {@code /3} side may name (the engine's board files allow 31). */
    public static final int MAX_ZONE = 31;

    /**
     * A side: its id, the map edge its combatants deploy on, the board deployment zone that wins over the edge (or
     * null), and its combatants ({@code units}).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Side(String side, String deploy, @Nullable Integer zone, List<Combatant> units) {
        /** The side's one combatant, for a duel's sides (and a free-for-all's). */
        public Combatant only() {
            if (units.size() != 1) {
                throw new IllegalStateException("Side " + side + " has " + units.size() + " combatants");
            }
            return units.getFirst();
        }

        /** A one-unit side's unit. */
        public Unit unit() {
            return only().unit();
        }

        /** A one-unit side's pilot. */
        public Pilot pilot() {
            return only().pilot();
        }

        /** A one-unit side's MMS faction. */
        public String faction() {
            return only().faction();
        }
    }

    /** A board assembled from tiles, {@code cols} across and row by row (e.g. Ishiyama's 10x10 cavern tiles). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BoardTiles(int cols, List<String> boards) {}

    /** One combatant: its MMS faction (= player) name, its unit and its pilot line. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Combatant(String faction, Unit unit, Pilot pilot) {}

    /** A combatant with the side it fights on. */
    public record Seat(Side side, Combatant combatant) {
        public String sideId() {
            return side.side();
        }

        public int externalId() {
            return combatant.unit().externalId();
        }

        /** "a" for a one-unit side, "a2" for the second combatant of a team side (lower case; logs upper-case it). */
        public String label() {
            return (side.units().size() == 1) ? side.side() : (side.side() + (side.units().indexOf(combatant) + 1));
        }
    }

    /** {@code externalId} is the unit's {@code id} in the MMS, so it is the entity id in the game. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Unit(int externalId, String fullname, String chassis, String model, int tonnage,
          @Nullable Integer mulId) {}

    /**
     * {@code hits}: pilot hits carried into the bout (0-5). {@code woundPenalty}: +N to BattleTech targets.
     * {@code spas}: the pilot's Special Pilot Abilities ({@code /2} and {@code /3}; empty for a {@code /1} document).
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pilot(String name, @Nullable String callsign, int gunnery, int piloting, int edge, int toughness,
          int initiativeModifier, int woundPenalty, int hits, List<Spa> spas) {}

    /**
     * One Special Pilot Ability ({@code /2}): {@code id} is a MegaMek pilot-option key (e.g. {@code sniper}),
     * {@code level} the rank the sheet holds it at (1 for an on/off ability), {@code choice} the value of a choice
     * ability (e.g. Human TRO's {@code Mek}) or null.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Spa(String id, int level, @Nullable String choice) {}

    /** The shape of an SPA id: a pilot-option key. */
    private static final Pattern SPA_ID = Pattern.compile("[a-z][a-z0-9_]*");

    // Every field is required (the manager always writes all of them, nulls included): a missing one is a contract
    // mismatch, not a zero.
    private static final ObjectMapper MAPPER = new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    public static S7ScenarioInput read(File file) throws IOException {
        return parse(MAPPER.readTree(file));
    }

    public static S7ScenarioInput parse(String json) throws IOException {
        return parse(MAPPER.readTree(json));
    }

    /**
     * Checks the version first, so an unknown one is refused as such. A {@code /1} or {@code /2} document is
     * reshaped into the {@code /3} model first: each side's unit and pilot become its one combatant. A {@code /1}
     * pilot gets an empty {@code spas} (whatever it carries: the field isn't {@code /1}'s); a {@code /2} pilot must
     * have the field.
     */
    private static S7ScenarioInput parse(JsonNode tree) throws IOException {
        String contract = tree.path("contract").isTextual() ? tree.path("contract").asText() : null;
        if ((contract == null) || !SUPPORTED.contains(contract)) {
            throw new IllegalArgumentException("Not an s7.scenario-input document this gateway reads (contract: "
                  + contract + "; it reads " + CONTRACT_V1 + ", " + CONTRACT_V2 + " and " + CONTRACT + ")");
        }
        if (!CONTRACT.equals(contract) && (tree instanceof ObjectNode document)) {
            document.put("format", DUEL);
            document.putNull("boardTiles");
            for (JsonNode side : tree.path("sides")) {
                if (side instanceof ObjectNode sideNode) {
                    if (CONTRACT_V1.equals(contract) && (sideNode.path("pilot") instanceof ObjectNode pilot)) {
                        pilot.putArray("spas");
                    }
                    ObjectNode combatant = MAPPER.createObjectNode();
                    combatant.set("faction", sideNode.remove("faction"));
                    combatant.set("unit", sideNode.remove("unit"));
                    combatant.set("pilot", sideNode.remove("pilot"));
                    ArrayNode units = sideNode.putArray("units");
                    units.add(combatant);
                    sideNode.putNull("zone");
                }
            }
        }
        S7ScenarioInput input = MAPPER.treeToValue(tree, S7ScenarioInput.class);
        input.validate();
        return input;
    }

    /** Whether this document is the first version (no SPAs). */
    public boolean isV1() {
        return CONTRACT_V1.equals(contract);
    }

    /** Whether this document is the multi-unit version, answered with {@code s7.bout-result/2}. */
    public boolean isMultiUnit() {
        return CONTRACT.equals(contract);
    }

    /** Whether this is a free-for-all: every side one combatant, nobody allied. */
    public boolean isFreeForAll() {
        return FFA.equals(format);
    }

    /**
     * Checks what the gateway relies on: the contract version, the bout id, the sides (a and b of one unit for
     * {@code /1}/{@code /2}; a, b, c... in order, 1-4 units each, for {@code /3}), distinct unit ids and faction names,
     * a zone in range, and well-formed SPAs (each a pilot-option key, at level 1 or more, at most once per pilot).
     */
    void validate() {
        if ((contract == null) || !SUPPORTED.contains(contract)) {
            throw new IllegalArgumentException("Not an s7.scenario-input document this gateway reads (contract: "
                  + contract + ")");
        }
        if ((boutId == null) || boutId.isBlank()) {
            throw new IllegalArgumentException(contract + ": boutId is missing");
        }
        if ((format == null) || !FORMATS.contains(format)) {
            throw new IllegalArgumentException(contract + ": unknown format " + format);
        }
        if ((sides == null) || sides.isEmpty()) {
            throw new IllegalArgumentException(contract + ": has no sides");
        }
        if (boardTiles != null) {
            if ((boardTiles.cols() < 1) || (boardTiles.boards() == null) || (boardTiles.boards().size() < 2)
                  || ((boardTiles.boards().size() % boardTiles.cols()) != 0)) {
                throw new IllegalArgumentException(contract + ": boardTiles must fill whole rows");
            }
            if (!boardTiles.boards().getFirst().equals(board)) {
                throw new IllegalArgumentException(contract + ": a tiled board's board is its first tile");
            }
        }
        if (isMultiUnit()) {
            validateSidesV3();
        } else if (sides.size() != 2) {
            throw new IllegalArgumentException(contract + ": needs exactly two sides");
        }
        Set<String> names = new HashSet<>();
        Set<Integer> ids = new HashSet<>();
        Set<String> factions = new HashSet<>();
        for (Side side : sides) {
            if ((side == null) || (side.units() == null) || side.units().isEmpty()) {
                throw new IllegalArgumentException(contract + ": every side needs a unit and a pilot");
            }
            if (!names.add(side.side())) {
                throw new IllegalArgumentException(contract + ": side " + side.side() + " appears twice");
            }
            if ((side.zone() != null) && ((side.zone() < 1) || (side.zone() > MAX_ZONE))) {
                throw new IllegalArgumentException(contract + ": side " + side.side() + "'s zone must be 1 to "
                      + MAX_ZONE);
            }
            for (Combatant combatant : side.units()) {
                if ((combatant == null) || (combatant.unit() == null) || (combatant.pilot() == null)) {
                    throw new IllegalArgumentException(contract + ": every side needs a unit and a pilot");
                }
                if ((combatant.unit().externalId() <= 0) || !ids.add(combatant.unit().externalId())) {
                    throw new IllegalArgumentException(contract + ": unit ids must be positive and distinct");
                }
                if (isMultiUnit() && ((combatant.faction() == null) || !factions.add(combatant.faction()))) {
                    throw new IllegalArgumentException(contract + ": every combatant needs its own faction name");
                }
                validateSpas(side.side(), combatant.pilot());
            }
        }
        if (!isMultiUnit() && !names.equals(Set.of("a", "b"))) {
            throw new IllegalArgumentException(contract + ": the sides must be \"a\" and \"b\"");
        }
        if (!isMultiUnit() && sides.stream().anyMatch(side -> side.units().size() != 1)) {
            throw new IllegalArgumentException(contract + ": a side carries one unit");
        }
    }

    private void validateSidesV3() {
        for (int i = 0; i < sides.size(); i++) {
            Side side = sides.get(i);
            if ((i >= SIDE_IDS.size()) || (side == null) || !SIDE_IDS.get(i).equals(side.side())) {
                throw new IllegalArgumentException(contract + ": the sides run a, b, c... in order (side " + (i + 1)
                      + ")");
            }
            if ((side.units() != null) && (side.units().size() > MAX_UNITS_PER_SIDE)) {
                throw new IllegalArgumentException(contract + ": side " + side.side() + " carries more than "
                      + MAX_UNITS_PER_SIDE + " units");
            }
        }
        if (isFreeForAll()) {
            if (sides.size() < MIN_FFA_SIDES) {
                throw new IllegalArgumentException(contract + ": a free-for-all needs at least " + MIN_FFA_SIDES
                      + " sides");
            }
            if (sides.stream().anyMatch(side -> (side.units() != null) && (side.units().size() != 1))) {
                throw new IllegalArgumentException(contract + ": a free-for-all side is one combatant");
            }
        } else if (sides.size() != 2) {
            throw new IllegalArgumentException(contract + ": a team bout has exactly two sides");
        }
    }

    private void validateSpas(String side, Pilot pilot) {
        List<Spa> spas = pilot.spas();
        if (spas == null) {
            throw new IllegalArgumentException(contract + ": side " + side + "'s pilot has no spas list");
        }
        Set<String> seen = new HashSet<>();
        for (Spa spa : spas) {
            if ((spa == null) || (spa.id() == null) || !SPA_ID.matcher(spa.id()).matches()) {
                throw new IllegalArgumentException(contract + ": side " + side + " has a malformed SPA id");
            }
            if (spa.level() < 1) {
                throw new IllegalArgumentException(contract + ": SPA " + spa.id() + " needs a level of 1 or more");
            }
            if ((spa.choice() != null) && spa.choice().isBlank()) {
                throw new IllegalArgumentException(contract + ": SPA " + spa.id() + " has a blank choice");
            }
            if (!seen.add(spa.id())) {
                throw new IllegalArgumentException(contract + ": side " + side + " lists SPA " + spa.id()
                      + " twice");
            }
        }
    }

    /** The bout id line the manager writes into the {@code .mms} it generates. */
    static final String MMS_BOUT_PREFIX = "# s7.bout: ";

    /**
     * Refuses a scenario file that names a different bout (a stale sidecar next to another scenario). A scenario
     * without the manager's bout line is accepted: it was written by hand for this document.
     */
    public void checkScenario(File scenario) throws IOException {
        for (String line : Files.readAllLines(scenario.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith(MMS_BOUT_PREFIX)) {
                String id = line.substring(MMS_BOUT_PREFIX.length()).strip();
                if (!id.equals(boutId)) {
                    throw new IllegalArgumentException("Scenario " + scenario + " is for bout " + id
                          + ", but its " + contract + " document is for bout " + boutId);
                }
                return;
            }
        }
    }

    public Side side(String name) {
        return sides.stream().filter(s -> s.side().equals(name)).findFirst().orElseThrow();
    }

    /** Every combatant with its side, side by side in document order. */
    public List<Seat> seats() {
        List<Seat> seats = new ArrayList<>();
        for (Side side : sides) {
            for (Combatant combatant : side.units()) {
                seats.add(new Seat(side, combatant));
            }
        }
        return seats;
    }

    /**
     * The document for a scenario: {@code explicit} if given, else the orchestrator's sidecar next to the scenario
     * file if there is one, else null (an ordinary scenario).
     */
    public static @Nullable File locate(@Nullable File scenario, @Nullable File explicit) {
        if (explicit != null) {
            return explicit;
        }
        if (scenario == null) {
            return null;
        }
        File sidecar = new File(scenario.getAbsoluteFile().getParentFile(), SIDECAR_NAME);
        return sidecar.isFile() ? sidecar : null;
    }
}
