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
import java.io.ObjectInputFilter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.function.Consumer;

import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;

/**
 * A campaign bout with human seats, live: a dedicated server with the manager's fixture loaded the way
 * {@link GatewayMain} loads it (board, zones, pilot lines, SPAs, turn limit), the gateway with seats and the
 * spectator feed, the bout's result reporter (to a mock manager endpoint), and the seat request opened through
 * {@link GatewayMain#openHumanSeats} - grants issued, Princess on the other combatants, the join deadline armed.
 */
final class S7SeatedBout implements AutoCloseable {

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    final S7ScenarioInput bout;
    final S7Seats.Grants grants;
    final File grantsFile;
    final Server server;
    final GatewayServer gateway;
    final GameBridge bridge;
    final SeatManager seats;
    final ScenarioSeeder seeder;
    final S7SeatFallback fallback;
    final S7Bout s7;
    final S7ResultReporter reporter;
    final S7ResultReporterTest.MockEndpoint endpoint;
    final Game game;

    /**
     * @param fixture    a directory under gateway/scenarios (scenario.mms + scenario-input.json)
     * @param humans     the factions people fly
     * @param deadline   the join deadline, in seconds
     * @param graceMillis how long a seat whose browser left is kept
     */
    S7SeatedBout(Path temp, String fixture, List<String> humans, int deadline, long graceMillis, int rounds,
          Consumer<Game> configure) throws Exception {
        File dir = new File("gateway/scenarios", fixture);
        Path mms = temp.resolve("scenario.mms");
        Files.copy(new File(dir, "scenario.mms").toPath(), mms);
        Files.copy(new File(dir, S7ScenarioInput.SIDECAR_NAME).toPath(), temp.resolve(S7ScenarioInput.SIDECAR_NAME));
        bout = S7ScenarioInput.read(temp.resolve(S7ScenarioInput.SIDECAR_NAME).toFile());
        StringBuilder request = new StringBuilder("{\"contract\":\"s7.seat-request/1\",\"boutId\":\"")
              .append(bout.boutId()).append("\",\"joinDeadlineSeconds\":").append(deadline).append(",\"seats\":[");
        for (int i = 0; i < humans.size(); i++) {
            String faction = humans.get(i);
            int unit = bout.seats().stream().filter(s -> s.combatant().faction().equals(faction)).findFirst()
                  .orElseThrow().externalId();
            request.append((i == 0) ? "" : ",").append("{\"faction\":\"").append(faction).append("\",\"unitId\":")
                  .append(unit).append('}');
        }
        request.append("]}");
        Files.writeString(temp.resolve(S7Seats.REQUEST_FILE), request.toString());
        S7Seats.Request seatRequest = S7Seats.read(temp.resolve(S7Seats.REQUEST_FILE).toFile(), bout);

        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        server = new Server(null, port, new TWGameManager(), false, "", null, true);
        gateway = new GatewayServer("127.0.0.1", 0).start();
        bridge = new GameBridge(server, gateway).start();
        seats = gateway.newSeatManager(server, null, graceMillis);
        seeder = new ScenarioSeeder(server);
        seeder.setNoRetreat(true);
        endpoint = new S7ResultReporterTest.MockEndpoint(S7ResultReporterTest.SECRET, () -> 200);
        reporter = new S7ResultReporter(endpoint.uri(), S7ResultReporterTest.SECRET,
              temp.resolve(GatewayMain.RESULT_FILE).toFile(), new long[] { 200, 500 });
        game = seeder.load(mms.toFile(), GatewayMain.prepareGame(bout, false, rounds).andThen(g -> {
            g.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0);
            configure.accept(g);
        }));
        s7 = new S7Bout(bout, reporter).attach(game);
        bridge.syncNow();
        grantsFile = temp.resolve(S7Seats.GRANTS_FILE).toFile();
        fallback = GatewayMain.openHumanSeats(seatRequest, bout, game, server, gateway, seats, seeder, true,
              grantsFile);
        grants = S7Seats.parseGrants(Files.readString(grantsFile.toPath()));
    }

    S7Seats.Grant grant(String faction) {
        return grants.seats().stream().filter(g -> g.faction().equals(faction)).findFirst().orElseThrow();
    }

    /** A browser with no link at all. */
    LiveGameHarness.Browser stranger() throws Exception {
        return new LiveGameHarness.Browser(gateway.port());
    }

    /** A browser opened from the bout's watch link. */
    LiveGameHarness.Browser watcher() throws Exception {
        return new LiveGameHarness.Browser(gateway.port(), "?watch=" + grants.spectatorToken());
    }

    /** A browser opened from a seat's join link (it then joins with the token). */
    LiveGameHarness.Browser seatBrowser() throws Exception {
        return new LiveGameHarness.Browser(gateway.port());
    }

    @Override
    public void close() {
        fallback.close();
        seeder.disconnectClients();
        seats.close();
        bridge.close();
        gateway.close();
        reporter.close();
        server.die();
        endpoint.close();
    }
}
