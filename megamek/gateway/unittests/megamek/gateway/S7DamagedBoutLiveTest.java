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
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Run L5 on a real dedicated server: the manager's damaged scenario loads through the gateway's own path
 * (ScenarioSeeder with the sidecar's pilot line), the tracked-damage Wolverine starts the bout damaged and the Shadow
 * Hawk clean, Princess plays both, and the signed s7.bout-result/3 reports the Wolverine still carrying that damage
 * (armor and structure only go down during a bout; the engine crit stays hit).
 */
class S7DamagedBoutLiveTest {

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

    @BeforeAll
    static void units() {
        MekSummaryCache.getInstance(true);
    }

    @Test
    void aDamagedMekStartsDamagedAndTheResultStillCarriesIt() throws Exception {
        Path mms = temp.resolve("scenario.mms");
        Path sidecar = temp.resolve(S7ScenarioInput.SIDECAR_NAME);
        Files.copy(S7DamagedBoutTest.DAMAGED_MMS.toPath(), mms);
        Files.copy(S7DamagedBoutTest.DAMAGED_INPUT.toPath(), sidecar);
        File located = S7ScenarioInput.locate(mms.toFile(), null);
        assertNotNull(located);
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
            Consumer<Game> prepare = GatewayMain.prepareGame(bout, true, ROUNDS).andThen(
                  g -> g.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0));
            Game game = seeder.load(mms.toFile(), prepare);
            S7Bout s7 = new S7Bout(bout, reporter).attach(game);

            // On the server's own game, before anyone connects: damaged in, clean in.
            Game served = (Game) server.getGame();
            S7DamagedBoutTest.assertWolverineDamaged(served.getEntity(101));
            S7DamagedBoutTest.assertClean(served.getEntity(201));
            // The pilot line still applies on top (the damage doesn't disturb the bridge's values).
            assertEquals(4, served.getEntity(101).getCrew().getGunnery());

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
        keepForTheManagersIngest(request);
        JsonNode doc = new ObjectMapper().readTree(request.body());
        assertEquals("s7.bout-result/3", doc.get("contract").asText());
        JsonNode wolverine = null;
        for (JsonNode unit : doc.get("units")) {
            if (unit.get("externalId").asInt() == 101) {
                wolverine = unit;
            }
        }
        assertNotNull(wolverine);
        JsonNode ct = null;
        for (JsonNode loc : wolverine.get("damage").get("locations")) {
            String name = loc.get("loc").asText();
            if (name.equals("LA")) {
                assertTrue(loc.get("armor").asInt() <= 4, "LA armor can only fall from 4: " + loc);
            } else if (name.equals("RT")) {
                assertTrue(loc.get("internal").asInt() <= 9, "RT structure can only fall from 9: " + loc);
            } else if (name.equals("CT")) {
                ct = loc;
                assertTrue(loc.get("rear").asInt() <= 3, "CT rear armor can only fall from 3: " + loc);
            }
        }
        assertNotNull(ct);
        boolean engineCrit = false;
        for (JsonNode crit : ct.get("crits")) {
            engineCrit |= crit.get("slot").asInt() == 2;
        }
        assertTrue(engineCrit, "the pre-existing engine crit is reported back: " + ct);
    }

    /**
     * build/gateway-s7-damaged/: the exact signed /3 document a real gateway sent for the damaged bout, so the
     * manager's tests can verify its signature and ingest its per-location damage (tests/integration/
     * gateway-live-damage.db.test.ts in the campaign manager).
     */
    private static void keepForTheManagersIngest(S7ResultReporterTest.MockEndpoint.Request request) throws Exception {
        Path dir = Path.of("build", "gateway-s7-damaged");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("bout-result.body.json"), request.body(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("bout-result.signature.txt"), request.signature(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("secret.txt"), S7ResultReporterTest.SECRET, StandardCharsets.UTF_8);
    }
}
