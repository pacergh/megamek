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

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Nullable;

/**
 * The Solaris VII campaign manager's {@code s7.scenario-input/1} document: the bout a generated MMS scenario belongs
 * to, and each side's full pilot line, including the values MMS v2 has no field for (edge, toughness, initiative
 * modifier, wound penalty). The manager's local orchestrator writes it as {@code scenario-input.json} beside the
 * {@code .mms}; the gateway applies those values to the loaded game ({@link S7PilotLine}) and reports the bout's result
 * as {@code s7.bout-result/1} ({@link S7BoutResult}).
 *
 * <p>This is the gateway's side of a JSON contract between two separate programs: the field names are the
 * contract's, and nothing of the manager's code is used here. A changed contract has a new version string, so an
 * unknown one is refused rather than guessed at.</p>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record S7ScenarioInput(String contract, String boutId, String campaignId, String title, String board,
      List<Side> sides, String mms) {

    public static final String CONTRACT = "s7.scenario-input/1";

    /** The file name the manager's local orchestrator gives the document, beside the scenario's {@code .mms}. */
    public static final String SIDECAR_NAME = "scenario-input.json";

    /** Side "a" or "b"; {@code faction} is the MMS faction (= player) name, {@code deploy} its map edge. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Side(String side, String faction, String deploy, Unit unit, Pilot pilot) {}

    /** {@code externalId} is the unit's {@code id} in the MMS, so it is the entity id in the game. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Unit(int externalId, String fullname, String chassis, String model, int tonnage,
          @Nullable Integer mulId) {}

    /** {@code hits}: pilot hits carried into the bout (0-5). {@code woundPenalty}: +N to BattleTech targets. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Pilot(String name, @Nullable String callsign, int gunnery, int piloting, int edge, int toughness,
          int initiativeModifier, int woundPenalty, int hits) {}

    // Every field is required (the manager always writes all of them, nulls included): a missing one is a contract
    // mismatch, not a zero.
    private static final ObjectMapper MAPPER = new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);

    public static S7ScenarioInput read(File file) throws IOException {
        return parse(MAPPER.readValue(file, S7ScenarioInput.class));
    }

    public static S7ScenarioInput parse(String json) throws IOException {
        return parse(MAPPER.readValue(json, S7ScenarioInput.class));
    }

    private static S7ScenarioInput parse(S7ScenarioInput input) {
        input.validate();
        return input;
    }

    /** Checks what the gateway relies on: the contract version, the bout id, one unit per side, distinct unit ids. */
    void validate() {
        if (!CONTRACT.equals(contract)) {
            throw new IllegalArgumentException("Not an " + CONTRACT + " document (contract: " + contract + ")");
        }
        if ((boutId == null) || boutId.isBlank()) {
            throw new IllegalArgumentException(CONTRACT + ": boutId is missing");
        }
        if ((sides == null) || (sides.size() != 2)) {
            throw new IllegalArgumentException(CONTRACT + ": needs exactly two sides");
        }
        Set<String> names = new HashSet<>();
        Set<Integer> ids = new HashSet<>();
        for (Side side : sides) {
            if ((side == null) || (side.unit() == null) || (side.pilot() == null)) {
                throw new IllegalArgumentException(CONTRACT + ": every side needs a unit and a pilot");
            }
            names.add(side.side());
            if ((side.unit().externalId() <= 0) || !ids.add(side.unit().externalId())) {
                throw new IllegalArgumentException(CONTRACT + ": unit ids must be positive and distinct");
            }
        }
        if (!names.equals(Set.of("a", "b"))) {
            throw new IllegalArgumentException(CONTRACT + ": the sides must be \"a\" and \"b\"");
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
                          + ", but its " + CONTRACT + " document is for bout " + boutId);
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
