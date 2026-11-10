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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.scenario.ScenarioLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P1: the seat-request / seat-grants contracts ({@link S7Seats}): a request is read strictly against its bout, and the
 * grants carry one unguessable join token per human seat (prefixed with the seat it opens) and a spectator token.
 * The sample request is the manager's generator output for the live 2v2 (byte-identical with its tests/fixtures).
 */
class S7SeatsTest {

    static final File TEAM_DIR = new File("gateway/scenarios/s7-live-2v2-sortek");
    static final File SAMPLE_REQUEST = new File("gateway/scenarios/s7-sample-seat-request.json");

    @TempDir
    Path temp;

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    static S7ScenarioInput team() throws Exception {
        return S7ScenarioInput.read(new File(TEAM_DIR, S7ScenarioInput.SIDECAR_NAME));
    }

    static Game teamGame() throws Exception {
        return (Game) new ScenarioLoader(new File(TEAM_DIR, "scenario.mms")).load().createGame();
    }

    @Test
    void readsTheManagersRequest() throws Exception {
        S7Seats.Request request = S7Seats.read(SAMPLE_REQUEST, team());
        assertEquals(S7Seats.REQUEST_CONTRACT, request.contract());
        assertEquals(600, request.joinDeadlineSeconds());
        assertEquals(Set.of("Blackhearts: Kai Vance", "Starlight Racers: Dex Orlov"), request.factions());
    }

    @Test
    void refusesARequestThatIsNotForThisBout() throws Exception {
        S7ScenarioInput bout = team();
        String good = Files.readString(SAMPLE_REQUEST.toPath());
        List<String> bad = List.of(
              good.replace("s7.seat-request/1", "s7.seat-request/2"),
              good.replace("cmsample0bout0000000012", "cmsample0bout0000000099"),
              good.replace("600", "1"),
              good.replace("600", "999999"),
              good.replace("\"unitId\": 101", "\"unitId\": 102"),
              good.replace("Kai Vance", "Nobody"),
              good.replace("Starlight Racers: Dex Orlov", "Blackhearts: Kai Vance").replace("201", "101"),
              good.replace("\"joinDeadlineSeconds\": 600,", ""),
              "{\"contract\":\"s7.seat-request/1\",\"boutId\":\"cmsample0bout0000000012\",\"joinDeadlineSeconds\":60,"
                    + "\"seats\":[]}");
        for (String json : bad) {
            assertThrows(Exception.class, () -> S7Seats.parse(json, bout), json);
        }
    }

    @Test
    void issuesOneJoinTokenPerHumanSeatAndASpectatorToken() throws Exception {
        S7ScenarioInput bout = team();
        Game game = teamGame();
        S7Seats.Request request = S7Seats.read(SAMPLE_REQUEST, bout);
        Instant now = Instant.parse("2026-11-10T20:00:00Z");
        S7Seats.Grants grants = S7Seats.issue(request, bout, game, true, now, new SecureRandom());

        assertEquals(S7Seats.GRANTS_CONTRACT, grants.contract());
        assertEquals(bout.boutId(), grants.boutId());
        assertEquals(now.plusSeconds(600), grants.deadline());
        assertEquals(2, grants.seats().size(), "only the human seats; Mara and Ivo are Princess'");
        S7Seats.Grant kai = grants.seats().getFirst();
        assertEquals("Blackhearts: Kai Vance", kai.faction());
        assertEquals("a", kai.side());
        assertEquals(101, kai.unitId());
        assertEquals(game.getEntity(101).getOwnerId(), kai.playerId());
        assertTrue(kai.token().startsWith("a-101-"), kai.token());
        S7Seats.Grant dex = grants.seats().get(1);
        assertTrue(dex.token().startsWith("b-201-"), dex.token());
        assertTrue(grants.spectatorToken().startsWith(S7Seats.WATCH_PREFIX));
        // 24 random bytes (32 base64url characters) after the seat prefix.
        assertEquals(32, kai.token().length() - "a-101-".length());

        assertSame(kai, grants.forToken(kai.token()));
        assertSame(dex, grants.forPlayer(dex.playerId()));
        assertNull(grants.forToken(kai.token() + "x"));
        assertNull(grants.forToken(null));
        assertTrue(grants.isSpectatorToken(grants.spectatorToken()));
        assertFalse(grants.isSpectatorToken(kai.token()));

        // Per bout: a second issue of the same request gets new tokens.
        Set<String> tokens = new HashSet<>();
        for (int i = 0; i < 50; i++) {
            S7Seats.Grants again = S7Seats.issue(request, bout, game, true, now, new SecureRandom());
            again.seats().forEach(g -> tokens.add(g.token()));
            tokens.add(again.spectatorToken());
        }
        assertEquals(150, tokens.size(), "no token repeats");

        // Spectating off: no spectator token.
        assertNull(S7Seats.issue(request, bout, game, false, now, new SecureRandom()).spectatorToken());
    }

    @Test
    void writesTheGrantsForTheManager() throws Exception {
        S7ScenarioInput bout = team();
        S7Seats.Grants grants = S7Seats.issue(S7Seats.read(SAMPLE_REQUEST, bout), bout, teamGame(), true,
              Instant.now(), new SecureRandom());
        File file = temp.resolve(S7Seats.GRANTS_FILE).toFile();
        S7Seats.write(grants, file);
        assertEquals(grants, S7Seats.parseGrants(Files.readString(file.toPath())));
        assertFalse(new File(file.getPath() + ".tmp").exists());
        // The manager reads exactly these fields.
        String json = Files.readString(file.toPath());
        for (String field : List.of("\"contract\"", "\"boutId\"", "\"issuedAt\"", "\"joinDeadline\"", "\"seats\"",
              "\"faction\"", "\"side\"", "\"unitId\"", "\"playerId\"", "\"token\"", "\"spectatorToken\"")) {
            assertTrue(json.contains(field), field);
        }
        assertNotEquals(grants.seats().get(0).token(), grants.seats().get(1).token());
    }

    @Test
    void findsTheRequestBesideTheDocument() throws Exception {
        File doc = temp.resolve(S7ScenarioInput.SIDECAR_NAME).toFile();
        Files.writeString(doc.toPath(), "{}");
        assertNull(S7Seats.locate(doc, null));
        File request = temp.resolve(S7Seats.REQUEST_FILE).toFile();
        Files.writeString(request.toPath(), "{}");
        assertEquals(request.getAbsoluteFile(), S7Seats.locate(doc, null).getAbsoluteFile());
        File explicit = temp.resolve("other.json").toFile();
        assertEquals(explicit, S7Seats.locate(doc, explicit));
        assertNull(S7Seats.locate(null, null));
    }

    @Test
    void readsTheManagersStartNowForThisBoutOnly() throws Exception {
        File start = temp.resolve(S7Seats.START_FILE).toFile();
        assertFalse(S7Seats.readStart(start, "bout-1"), "no file, no start");
        Files.writeString(start.toPath(), "{\"contract\":\"s7.seat-start/1\",\"boutId\":\"bout-1\","
              + "\"requestedAt\":\"3067-01-01T00:00:00Z\"}");
        assertTrue(S7Seats.readStart(start, "bout-1"));
        assertThrows(IllegalArgumentException.class, () -> S7Seats.readStart(start, "bout-2"), "another bout's");
        Files.writeString(start.toPath(), "{\"contract\":\"s7.seat-start/2\",\"boutId\":\"bout-1\"}");
        assertThrows(IllegalArgumentException.class, () -> S7Seats.readStart(start, "bout-1"), "another contract");
        Files.writeString(start.toPath(), "{\"contract\":\"s7.seat-st");
        assertFalse(S7Seats.readStart(start, "bout-1"), "half-written: not yet");
        // The manager's own sample (its generator's output, byte-identical with tests/fixtures there) for the 2v2.
        S7ScenarioInput team = S7ScenarioInput.read(new File(TEAM_DIR, S7ScenarioInput.SIDECAR_NAME));
        assertTrue(S7Seats.readStart(new File("gateway/scenarios/s7-sample-seat-start.json"), team.boutId()));
    }
}
