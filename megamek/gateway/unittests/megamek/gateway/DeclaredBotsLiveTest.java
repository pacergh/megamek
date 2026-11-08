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

import java.io.ObjectInputFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Bots declared by the scenario itself (an MMS {@code bot:} block per faction), on a real dedicated server without
 * {@code --bots}: the Solaris VII manager's training bouts declare the sides Princess plays. One declared faction
 * leaves the other an open seat for a human; both declared, the bout plays itself and reports its result.
 */
class DeclaredBotsLiveTest {

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    private static final int ROUNDS = 2;
    private static final long[] FAST = { 200, 500 };
    private static final String FACTION_A = "Blackhearts: Kai Vance";
    private static final String FACTION_B = "Starlight Racers: Dex Orlov";
    /** What the manager writes for a Princess side: default behavior, and no retreat from the arena. */
    private static final String BOT_BLOCK = """
              bot:
                selfpreservation: 5
                fallshame: 5
                hyperaggression: 5
                herdmentality: 5
                bravery: 5
                forcedwithdraw: false
                flee: false
          """;

    @TempDir
    Path temp;

    @Test
    void onlyTheDeclaredFactionGetsPrincessTheOtherStaysAnOpenSeat() throws Exception {
        Path mms = scenarioDeclaring(FACTION_B);
        Server server = newServer();
        ScenarioSeeder seeder = new ScenarioSeeder(server);
        try {
            seeder.setNoRetreat(true);
            seeder.load(mms.toFile(), GatewayMain.prepareGame(null, false, ROUNDS).andThen(noAutosaves()));
            assertEquals(List.of(FACTION_B), seeder.connectDeclaredBots());
        } finally {
            seeder.disconnectClients();
            server.die();
        }
    }

    @Test
    void aBoutWithEveryFactionDeclaredPlaysItselfAndReports() throws Exception {
        Path mms = scenarioDeclaring(FACTION_A, FACTION_B);
        Path sidecar = temp.resolve(S7ScenarioInput.SIDECAR_NAME);
        Files.copy(S7ScenarioInputTest.SAMPLE_INPUT.toPath(), sidecar);
        S7ScenarioInput bout = S7ScenarioInput.read(sidecar.toFile());
        bout.checkScenario(mms.toFile());

        Server server = newServer();
        S7ResultReporterTest.MockEndpoint endpoint = new S7ResultReporterTest.MockEndpoint(
              S7ResultReporterTest.SECRET, () -> 200);
        ScenarioSeeder seeder = new ScenarioSeeder(server);
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), S7ResultReporterTest.SECRET,
              temp.resolve(GatewayMain.RESULT_FILE).toFile(), FAST)) {
            seeder.setNoRetreat(true);
            // Not --bots: the round limit is the engine's game turn limit.
            Game game = seeder.load(mms.toFile(), GatewayMain.prepareGame(bout, false, ROUNDS).andThen(noAutosaves()));
            S7Bout s7 = new S7Bout(bout, reporter).attach(game);
            assertEquals(List.of(FACTION_A, FACTION_B), seeder.connectDeclaredBots());
            assertEquals(S7ResultReporter.Delivery.POSTED, s7.delivery().get(5, TimeUnit.MINUTES));
        } finally {
            seeder.disconnectClients();
            server.die();
            endpoint.close();
        }
        assertEquals(1, endpoint.received.size());
    }

    /** The sample bout's scenario with a {@code bot:} block added to the named factions. */
    private Path scenarioDeclaring(String... factions) throws Exception {
        String text = Files.readString(S7ScenarioInputTest.SAMPLE_MMS.toPath(), StandardCharsets.UTF_8);
        for (String faction : factions) {
            String header = "  - name: \"" + faction + "\"\n    deploy: ";
            int at = text.indexOf(header);
            int lineEnd = text.indexOf('\n', at + header.length());
            text = text.substring(0, lineEnd + 1) + BOT_BLOCK + text.substring(lineEnd + 1);
        }
        Path mms = temp.resolve("scenario.mms");
        Files.writeString(mms, text, StandardCharsets.UTF_8);
        return mms;
    }

    private static Server newServer() throws Exception {
        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        return new Server(null, port, new TWGameManager(), false, "", null, true);
    }

    /** No round autosaves in tests (see LiveGameHarness). */
    private static Consumer<Game> noAutosaves() {
        return game -> game.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0);
    }
}
