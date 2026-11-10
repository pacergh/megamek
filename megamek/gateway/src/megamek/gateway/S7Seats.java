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
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.annotation.Nullable;
import megamek.common.Player;
import megamek.common.game.Game;

/**
 * Human seats for a Solaris VII campaign bout: which of the bout's combatants a person flies, and the tokens that let
 * exactly those people in. Two versioned JSON contracts with the campaign manager (a separate program), beside the
 * bout's {@code scenario-input.json}:
 *
 * <ul>
 *   <li><b>{@code s7.seat-request/1}</b> ({@link #REQUEST_FILE}, manager to gateway): the factions a human will fly
 *   (each named with its unit id, which must be that faction's unit in the scenario-input) and how long to wait for
 *   them ({@code joinDeadlineSeconds}). Every combatant not listed is flown by Princess from the start.</li>
 *   <li><b>{@code s7.seat-grants/1}</b> ({@link #GRANTS_FILE}, gateway to manager, written once the game is loaded,
 *   which is the gateway's answer to the launch): one <b>join token</b> per requested seat, admitting a browser to
 *   that seat only, and one <b>spectator token</b> admitting a browser to the read-only omniscient view. Tokens are
 *   per bout, unguessable (24 random bytes) and carry the seat they grant in their prefix ({@code a-101-…}, the side
 *   and the unit; {@code watch-…} for the spectator token) so a link can be read at a glance. The grant lists the
 *   faction, side, unit and MegaMek player each token is for.</li>
 *   <li><b>{@code s7.seat-start/1}</b> ({@link #START_FILE}, manager to gateway, E4): the GM's "Start now" -
 *   {@code { contract, boutId, requestedAt }} written once the game is live. The gateway's seat fallback then gives
 *   Princess every seat still unclaimed at once, without waiting out the join deadline; seats already held stay
 *   human. A file for another bout is ignored.</li>
 * </ul>
 *
 * <p>A seat not claimed by its join deadline is flown by Princess ({@link S7SeatFallback}), so a bout never waits on
 * a human forever. The seat-request leaves the scenario-input's unit and pilot payloads alone: seats ride beside the
 * pilot line, not inside it. Nothing of the manager's code is used here; only the field names are shared.</p>
 */
public final class S7Seats {

    public static final String REQUEST_CONTRACT = "s7.seat-request/1";
    public static final String GRANTS_CONTRACT = "s7.seat-grants/1";
    /** Beside the scenario-input document. */
    public static final String REQUEST_FILE = "seat-request.json";
    /** Written beside the scenario-input document once the game is loaded and the tokens are live. */
    public static final String GRANTS_FILE = "seat-grants.json";
    /** E4: the GM's "Start now" signal, beside the request. */
    public static final String START_CONTRACT = "s7.seat-start/1";
    public static final String START_FILE = "seat-start.json";
    /** The shortest and longest join deadline a request may ask for. */
    public static final int MIN_DEADLINE_SECONDS = 5;
    public static final int MAX_DEADLINE_SECONDS = 24 * 60 * 60;
    /** The spectator token's prefix. */
    public static final String WATCH_PREFIX = "watch-";
    private static final int TOKEN_BYTES = 24;

    private S7Seats() {}

    /** One seat a human will fly: the faction (= MegaMek player) and, as a cross-check, its unit's id. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RequestedSeat(String faction, int unitId) {}

    /** The manager's {@code s7.seat-request/1}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Request(String contract, String boutId, int joinDeadlineSeconds, List<RequestedSeat> seats) {
        public Set<String> factions() {
            Set<String> factions = new HashSet<>();
            seats.forEach(seat -> factions.add(seat.faction()));
            return factions;
        }
    }

    /** One issued seat: who it is for in the game, and its join token. */
    public record Grant(String faction, String side, int unitId, int playerId, String token) {}

    /** The gateway's {@code s7.seat-grants/1}. */
    public record Grants(String contract, String boutId, String issuedAt, String joinDeadline, List<Grant> seats,
          @Nullable String spectatorToken) {

        public Instant deadline() {
            return Instant.parse(joinDeadline);
        }

        public @Nullable Grant forPlayer(int playerId) {
            return seats.stream().filter(g -> g.playerId() == playerId).findFirst().orElse(null);
        }

        /** The grant this join token opens, or null (compared in constant time). */
        public @Nullable Grant forToken(@Nullable String token) {
            if (token == null) {
                return null;
            }
            Grant found = null;
            for (Grant grant : seats) {
                if (tokenEquals(grant.token(), token)) {
                    found = grant;
                }
            }
            return found;
        }

        public boolean isSpectatorToken(@Nullable String token) {
            return (spectatorToken != null) && tokenEquals(spectatorToken, token);
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
          .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
          .enable(SerializationFeature.INDENT_OUTPUT);

    /** The seat-request beside a bout's scenario-input document ({@code explicit} wins), or null when there is none. */
    public static @Nullable File locate(@Nullable File boutFile, @Nullable File explicit) {
        if (explicit != null) {
            return explicit;
        }
        if (boutFile == null) {
            return null;
        }
        File sidecar = new File(boutFile.getAbsoluteFile().getParentFile(), REQUEST_FILE);
        return sidecar.isFile() ? sidecar : null;
    }

    public static Request read(File file, S7ScenarioInput bout) throws IOException {
        return parse(MAPPER.readTree(file), bout);
    }

    public static Request parse(String json, S7ScenarioInput bout) throws IOException {
        return parse(MAPPER.readTree(json), bout);
    }

    /**
     * Reads a request strictly against its bout: the version, the same bout id, a deadline in range, and every seat
     * one of the bout's combatants (named by its faction, with that faction's unit id), each at most once.
     */
    private static Request parse(JsonNode tree, S7ScenarioInput bout) throws IOException {
        String contract = tree.path("contract").isTextual() ? tree.path("contract").asText() : null;
        if (!REQUEST_CONTRACT.equals(contract)) {
            throw new IllegalArgumentException("Not an " + REQUEST_CONTRACT + " document (contract: " + contract + ")");
        }
        Request request = MAPPER.treeToValue(tree, Request.class);
        if (!bout.boutId().equals(request.boutId())) {
            throw new IllegalArgumentException("The seat-request is for bout " + request.boutId() + ", not "
                  + bout.boutId());
        }
        if ((request.joinDeadlineSeconds() < MIN_DEADLINE_SECONDS)
              || (request.joinDeadlineSeconds() > MAX_DEADLINE_SECONDS)) {
            throw new IllegalArgumentException("joinDeadlineSeconds must be " + MIN_DEADLINE_SECONDS + "-"
                  + MAX_DEADLINE_SECONDS + ", not " + request.joinDeadlineSeconds());
        }
        if ((request.seats() == null) || request.seats().isEmpty()) {
            throw new IllegalArgumentException("A seat-request names at least one human seat");
        }
        Map<String, Integer> units = new LinkedHashMap<>();
        for (S7ScenarioInput.Seat seat : bout.seats()) {
            units.put(seat.combatant().faction(), seat.externalId());
        }
        Set<String> seen = new HashSet<>();
        for (RequestedSeat seat : request.seats()) {
            Integer unit = units.get(seat.faction());
            if (unit == null) {
                throw new IllegalArgumentException("No combatant '" + seat.faction() + "' in bout " + bout.boutId());
            }
            if (unit != seat.unitId()) {
                throw new IllegalArgumentException("'" + seat.faction() + "' flies unit " + unit + ", not "
                      + seat.unitId());
            }
            if (!seen.add(seat.faction())) {
                throw new IllegalArgumentException("Seat '" + seat.faction() + "' is requested twice");
            }
        }
        return request;
    }

    /**
     * Issues the tokens for a loaded game: one per requested seat (for that faction's MegaMek player) and, unless
     * spectating is off, one spectator token. The deadline counts from {@code now}.
     */
    /**
     * E4: whether {@code file} is this bout's "Start now" ({@code s7.seat-start/1} for {@code boutId}). A missing or
     * unreadable file (the manager may be mid-write) is not a start; a document for another bout or of another
     * contract is refused.
     */
    public static boolean readStart(File file, String boutId) {
        if (!file.isFile()) {
            return false;
        }
        try {
            JsonNode node = MAPPER.readTree(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if ((node == null) || !START_CONTRACT.equals(node.path("contract").asText())) {
                throw new IllegalArgumentException("Not an " + START_CONTRACT + " document");
            }
            if (!boutId.equals(node.path("boutId").asText())) {
                throw new IllegalArgumentException("A start for bout " + node.path("boutId").asText() + ", not "
                      + boutId);
            }
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public static Grants issue(Request request, S7ScenarioInput bout, Game game, boolean spectators, Instant now,
          SecureRandom random) {
        List<Grant> grants = new ArrayList<>();
        for (S7ScenarioInput.Seat seat : bout.seats()) {
            if (!request.factions().contains(seat.combatant().faction())) {
                continue;
            }
            Player player = S7Boards.playerOf(game, seat.combatant());
            String token = seat.sideId() + "-" + seat.externalId() + "-" + randomToken(random);
            grants.add(new Grant(seat.combatant().faction(), seat.sideId(), seat.externalId(), player.getId(), token));
        }
        return new Grants(GRANTS_CONTRACT, bout.boutId(), now.toString(),
              now.plusSeconds(request.joinDeadlineSeconds()).toString(), List.copyOf(grants),
              spectators ? WATCH_PREFIX + randomToken(random) : null);
    }

    /**
     * Writes the grants for the manager: to a temporary file first, readable by the owner only where the file system
     * allows it, then moved into place, so a reader never sees half a document.
     */
    public static void write(Grants grants, File file) throws IOException {
        Path target = file.toPath();
        Path temp = target.resolveSibling(file.getName() + ".tmp");
        Files.writeString(temp, toJson(grants), StandardCharsets.UTF_8);
        try {
            Files.setPosixFilePermissions(temp, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // not a POSIX file system: the work directory's own permissions apply
        }
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public static String toJson(Grants grants) throws IOException {
        return MAPPER.writeValueAsString(grants) + "\n";
    }

    public static Grants parseGrants(String json) throws IOException {
        return MAPPER.readValue(json, Grants.class);
    }

    static String randomToken(SecureRandom random) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static boolean tokenEquals(String expected, @Nullable String presented) {
        return (presented != null) && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
              presented.getBytes(StandardCharsets.UTF_8));
    }
}
