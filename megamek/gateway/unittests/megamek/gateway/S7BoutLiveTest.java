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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.ObjectInputFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Crew;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A whole campaign bout on a real dedicated server: the manager's generated scenario and its scenario-input sidecar,
 * Princess on both sides, the engine's turn limit, and the signed s7.bout-result/3 arriving at a mock of the manager's
 * results endpoint. The body and signature it received are kept in build/gateway-s7/ so the manager's own verifier
 * can be run over them (see INTEGRATION-I2-REPORT.md).
 */
class S7BoutLiveTest {

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    private static final int ROUNDS = 2;
    private static final long[] FAST = { 200, 500 };

    @TempDir
    Path temp;

    @Test
    void aBoutPlaysItselfAndPostsItsSignedResult() throws Exception {
        Path mms = temp.resolve("scenario.mms");
        Path sidecar = temp.resolve(S7ScenarioInput.SIDECAR_NAME);
        Files.copy(S7ScenarioInputTest.SAMPLE_MMS.toPath(), mms);
        Files.copy(S7ScenarioInputTest.SAMPLE_INPUT.toPath(), sidecar);
        File located = S7ScenarioInput.locate(mms.toFile(), null);
        assertNotNull(located, "the sidecar is found beside the scenario, as the orchestrator writes it");
        S7ScenarioInput bout = S7ScenarioInput.read(located);
        bout.checkScenario(mms.toFile());

        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        Server server = new Server(null, port, new TWGameManager(), false, "", null, true);
        S7ResultReporterTest.MockEndpoint endpoint = new S7ResultReporterTest.MockEndpoint(
              S7ResultReporterTest.SECRET, () -> 200);
        File resultFile = temp.resolve(GatewayMain.RESULT_FILE).toFile();
        ScenarioSeeder seeder = new ScenarioSeeder(server);
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), S7ResultReporterTest.SECRET,
              resultFile, FAST)) {
            seeder.setNoRetreat(true);
            // No round autosaves in tests (see LiveGameHarness).
            Consumer<Game> prepare = GatewayMain.prepareGame(bout, true, ROUNDS).andThen(
                  g -> g.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0));
            Game game = seeder.load(mms.toFile(), prepare);
            S7Bout s7 = new S7Bout(bout, reporter).attach(game);

            // The pilot line is on the server's own game before anyone connects.
            Crew kai = ((Game) server.getGame()).getEntity(101).getCrew();
            assertEquals(1, kai.getToughness(0));
            assertEquals(2, kai.getOptions().intOption(OptionsConstants.EDGE));
            assertEquals(4, kai.getGunnery());

            seeder.connectBots(ROUNDS, 0);
            assertEquals(S7ResultReporter.Delivery.POSTED, s7.delivery().get(5, TimeUnit.MINUTES));
        } finally {
            seeder.disconnectClients();
            server.die();
            endpoint.close();
        }

        assertEquals(1, endpoint.received.size());
        S7ResultReporterTest.MockEndpoint.Request request = endpoint.received.getFirst();
        assertTrue(request.signatureValid());
        keepForTheManagersVerifier(request);

        JsonNode doc = new ObjectMapper().readTree(request.body());
        assertEquals("s7.bout-result/3", doc.get("contract").asText());
        assertEquals(bout.boutId(), doc.get("boutId").asText());
        assertTrue(doc.get("rounds").asInt() <= ROUNDS, "the turn limit ends the bout: " + doc.get("rounds"));
        String winner = doc.get("outcome").get("winner").asText();
        String reason = doc.get("outcome").get("reason").asText();
        assertTrue(Set.of("a", "b", "draw").contains(winner));
        if (winner.equals("draw") && (doc.get("rounds").asInt() == ROUNDS)) {
            assertEquals("timeout", reason);
        }
        Set<Integer> ids = new HashSet<>();
        for (JsonNode unit : doc.get("units")) {
            ids.add(unit.get("externalId").asInt());
            assertTrue(unit.get("armorMax").asInt() > 0);
            assertTrue(unit.get("internalMax").asInt() > 0);
            assertTrue(Set.of("intact", "damaged", "destroyed").contains(unit.get("state").asText()));
        }
        assertEquals(Set.of(101, 201), ids);
        assertTrue(doc.get("log").size() > 0, "the game log travels with the result");
        assertEquals(request.body(), Files.readString(resultFile.toPath()), "and the same document is on disk");
    }

    /** build/gateway-s7/: the exact bytes and header a real gateway sent, for the cross-check with the manager. */
    private static void keepForTheManagersVerifier(S7ResultReporterTest.MockEndpoint.Request request)
          throws Exception {
        Path dir = Path.of("build", "gateway-s7");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("bout-result.body.json"), request.body(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("bout-result.signature.txt"), request.signature(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("secret.txt"), S7ResultReporterTest.SECRET, StandardCharsets.UTF_8);
    }
}
