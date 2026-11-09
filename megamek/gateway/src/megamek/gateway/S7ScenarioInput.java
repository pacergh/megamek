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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.Nullable;

/**
 * The Solaris VII campaign manager's {@code s7.scenario-input} document: the bout a generated MMS scenario belongs
 * to, and each side's full pilot line, including the values MMS v2 has no field for (edge, toughness, initiative
 * modifier, wound penalty). The manager's local orchestrator writes it as {@code scenario-input.json} beside the
 * {@code .mms}; the gateway applies those values to the loaded game ({@link S7PilotLine}) and reports the bout's result
 * as {@code s7.bout-result/1} ({@link S7BoutResult}).
 *
 * <p>Two versions load. {@code /2} ({@link #CONTRACT}) is {@code /1} plus each pilot's {@code spas}: the Special Pilot
 * Abilities (MegaMek pilot-option keys) the pilot's class features map to, applied by {@link S7PilotSpas}. A
 * {@code /1} document ({@link #CONTRACT_V1}) reads as one whose pilots have no SPAs. Every {@code /1} field means the
 * same in {@code /2}.</p>
 *
 * <p>This is the gateway's side of a JSON contract between two separate programs: the field names are the
 * contract's, and nothing of the manager's code is used here. A changed contract has a new version string, so an
 * unknown one is refused rather than guessed at.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record S7ScenarioInput(String contract, String boutId, String campaignId, String title, String board,
      List<Side> sides, String mms) {

    /** The current version: {@code /1} plus each pilot's {@code spas}. */
    public static final String CONTRACT = "s7.scenario-input/2";

    /** The first version, still accepted: its pilots have no SPAs. */
    public static final String CONTRACT_V1 = "s7.scenario-input/1";

    /** The versions this gateway loads. */
    public static final Set<String> SUPPORTED = Set.of(CONTRACT_V1, CONTRACT);

    /** The file name the manager's local orchestrator gives the document, beside the scenario's {@code .mms}. */
    public static final String SIDECAR_NAME = "scenario-input.json";

    /** Side "a" or "b"; {@code faction} is the MMS faction (= player) name, {@code deploy} its map edge. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Side(String side, String faction, String deploy, Unit unit, Pilot pilot) {}

    /** {@code externalId} is the unit's {@code id} in the MMS, so it is the entity id in the game. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Unit(int externalId, String fullname, String chassis, String model, int tonnage,
          @Nullable Integer mulId) {}

    /**
     * {@code hits}: pilot hits carried into the bout (0-5). {@code woundPenalty}: +N to BattleTech targets.
     * {@code spas}: the pilot's Special Pilot Abilities ({@code /2}; empty for a {@code /1} document).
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
     * Checks the version first, so an unknown one is refused as such. A {@code /1} pilot gets an empty {@code spas}
     * (whatever it carries: the field isn't {@code /1}'s); a {@code /2} pilot must have the field.
     */
    private static S7ScenarioInput parse(JsonNode tree) throws IOException {
        String contract = tree.path("contract").isTextual() ? tree.path("contract").asText() : null;
        if ((contract == null) || !SUPPORTED.contains(contract)) {
            throw new IllegalArgumentException("Not an s7.scenario-input document this gateway reads (contract: "
                  + contract + "; it reads " + CONTRACT_V1 + " and " + CONTRACT + ")");
        }
        if (CONTRACT_V1.equals(contract)) {
            for (JsonNode side : tree.path("sides")) {
                if (side.path("pilot") instanceof ObjectNode pilot) {
                    pilot.putArray("spas");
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

    /**
     * Checks what the gateway relies on: the contract version, the bout id, one unit per side, distinct unit ids, and
     * well-formed SPAs (each a pilot-option key, at level 1 or more, at most once per pilot).
     */
    void validate() {
        if ((contract == null) || !SUPPORTED.contains(contract)) {
            throw new IllegalArgumentException("Not an s7.scenario-input document this gateway reads (contract: "
                  + contract + ")");
        }
        if ((boutId == null) || boutId.isBlank()) {
            throw new IllegalArgumentException(contract + ": boutId is missing");
        }
        if ((sides == null) || (sides.size() != 2)) {
            throw new IllegalArgumentException(contract + ": needs exactly two sides");
        }
        Set<String> names = new HashSet<>();
        Set<Integer> ids = new HashSet<>();
        for (Side side : sides) {
            if ((side == null) || (side.unit() == null) || (side.pilot() == null)) {
                throw new IllegalArgumentException(contract + ": every side needs a unit and a pilot");
            }
            names.add(side.side());
            if ((side.unit().externalId() <= 0) || !ids.add(side.unit().externalId())) {
                throw new IllegalArgumentException(contract + ": unit ids must be positive and distinct");
            }
            validateSpas(side);
        }
        if (!names.equals(Set.of("a", "b"))) {
            throw new IllegalArgumentException(contract + ": the sides must be \"a\" and \"b\"");
        }
    }

    private void validateSpas(Side side) {
        List<Spa> spas = side.pilot().spas();
        if (spas == null) {
            throw new IllegalArgumentException(contract + ": side " + side.side() + "'s pilot has no spas list");
        }
        Set<String> seen = new HashSet<>();
        for (Spa spa : spas) {
            if ((spa == null) || (spa.id() == null) || !SPA_ID.matcher(spa.id()).matches()) {
                throw new IllegalArgumentException(contract + ": side " + side.side() + " has a malformed SPA id");
            }
            if (spa.level() < 1) {
                throw new IllegalArgumentException(contract + ": SPA " + spa.id() + " needs a level of 1 or more");
            }
            if ((spa.choice() != null) && spa.choice().isBlank()) {
                throw new IllegalArgumentException(contract + ": SPA " + spa.id() + " has a blank choice");
            }
            if (!seen.add(spa.id())) {
                throw new IllegalArgumentException(contract + ": side " + side.side() + " lists SPA " + spa.id()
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
