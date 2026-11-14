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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.MMConstants;
import megamek.common.Player;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.common.units.Entity;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;

/**
 * T1: the arena-wiring run's live bouts, each the manager's own generated scenario (gateway/scenarios/s7-live-*,
 * byte-identical with its tests/fixtures), played on a real dedicated server with Princess flying every combatant:
 * a 1v1 at The Highmount ({@code /2}), a 2v2 at The Sortek, a 4v4 at Defiance Arena and a six-entrant free-for-all at
 * Defiance ({@code /3}). Each checks that every unit seats on its arena's board (ours), deploys in its side's zone,
 * carries its pilot line and SPAs, and that the result comes back as {@code s7.bout-result/4} per combatant ({@code /3}
 * for the duel). The engine's game turn limit ends each one: {@code -Ps7LiveRounds=N} plays longer (default 5).
 * Every result is kept in build/gateway-s7-multi/ for the report. Each bout is its own test class (S7Live*Test): the
 * engine's static server instance makes live games in one JVM cross-talk, and Gradle forks a JVM per class.
 */
final class S7LiveBouts {

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    private static final int ROUNDS = Integer.getInteger("s7LiveRounds", 5);
    private static final long[] FAST = { 200, 500 };
    private static final File SCENARIOS = new File("gateway/scenarios");

    private S7LiveBouts() {}

    /** Plays one fixture to its end; returns the result document the mock manager received. */
    static JsonNode play(Path temp, String fixture, int width, int height) throws Exception {
        Path mms = temp.resolve("scenario.mms");
        Files.copy(new File(new File(SCENARIOS, fixture), "scenario.mms").toPath(), mms);
        Files.copy(new File(new File(SCENARIOS, fixture), S7ScenarioInput.SIDECAR_NAME).toPath(),
              temp.resolve(S7ScenarioInput.SIDECAR_NAME));
        S7ScenarioInput bout = S7ScenarioInput.read(S7ScenarioInput.locate(mms.toFile(), null));
        bout.checkScenario(mms.toFile());

        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        Server server = new Server(null, port, new TWGameManager(), false, "", null, true);
        S7ResultReporterTest.MockEndpoint endpoint = new S7ResultReporterTest.MockEndpoint(
              S7ResultReporterTest.SECRET, () -> 200);
        File resultFile = temp.resolve(GatewayMain.RESULT_FILE).toFile();
        ScenarioSeeder seeder = new ScenarioSeeder(server);
        Map<Integer, Coords> deployedAt = new ConcurrentHashMap<>();
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), S7ResultReporterTest.SECRET,
              resultFile, FAST)) {
            seeder.setNoRetreat(true);
            Consumer<Game> prepare = GatewayMain.prepareGame(bout, true, ROUNDS).andThen(
                  g -> g.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0));
            Game game = seeder.load(mms.toFile(), prepare);
            S7Bout s7 = new S7Bout(bout, reporter).attach(game);

            // Seated on the arena's board, each unit with its own player, pilot line and SPAs, before anyone joins.
            Game served = (Game) server.getGame();
            Board board = served.getBoard(0);
            assertEquals(width, board.getWidth(), "the arena's board");
            assertEquals(height, board.getHeight(), "the arena's board");
            for (S7ScenarioInput.Seat seat : bout.seats()) {
                Entity entity = served.getEntity(seat.externalId());
                assertNotNull(entity, seat.label());
                Player owner = served.getPlayer(entity.getOwnerId());
                assertEquals(bout.isMultiUnit() ? seat.combatant().faction() : owner.getName(), owner.getName());
                S7ScenarioInput.Pilot pilot = seat.combatant().pilot();
                assertEquals(Math.max(0, pilot.edge()), entity.getCrew().getOptions().intOption(OptionsConstants.EDGE));
                for (S7ScenarioInput.Spa spa : pilot.spas()) {
                    assertTrue(entity.getCrew().getOptions().getOption(spa.id()).booleanValue()
                          || (spa.choice() != null), seat.label() + " " + spa.id());
                }
                if (seat.side().zone() != null) {
                    assertEquals(Board.encodeCustomDeploymentZoneID(seat.side().zone()), owner.getStartingPos(),
                          seat.label());
                }
            }
            // Where each unit first stood: a /3 bout deploys in round 0; the engine deploys a duel's units during round 1
            // (its round-0 deployment phase is skipped, as in every duel), so look at every phase until all are down.
            game.addGameListener(new GameListenerAdapter() {
                @Override
                public void gamePhaseChange(GamePhaseChangeEvent event) {
                    for (S7ScenarioInput.Seat seat : bout.seats()) {
                        Entity entity = game.getEntity(seat.externalId());
                        if ((entity != null) && entity.isDeployed() && (entity.getPosition() != null)) {
                            deployedAt.putIfAbsent(seat.externalId(), entity.getPosition());
                        }
                    }
                }
            });

            seeder.connectBots(ROUNDS, 0);
            assertEquals(S7ResultReporter.Delivery.POSTED, s7.delivery().get(14, TimeUnit.MINUTES));

            // Every unit deployed, and a zoned side inside its zone.
            assertEquals(bout.seats().size(), deployedAt.size(), "every unit deployed: " + deployedAt);
            for (S7ScenarioInput.Seat seat : bout.seats()) {
                if (seat.side().zone() != null) {
                    assertTrue(board.getCustomDeploymentZone(seat.side().zone()).contains(deployedAt.get(
                          seat.externalId())), seat.label() + " deployed at " + deployedAt.get(seat.externalId())
                          + ", outside zone " + seat.side().zone());
                }
            }
        } finally {
            seeder.disconnectClients();
            server.die();
            endpoint.close();
        }

        assertEquals(1, endpoint.received.size());
        S7ResultReporterTest.MockEndpoint.Request request = endpoint.received.getFirst();
        assertTrue(request.signatureValid());
        JsonNode doc = new ObjectMapper().readTree(request.body());
        keep(fixture, request.body(), deployedAt);
        assertEquals(bout.boutId(), doc.get("boutId").asText());
        assertTrue(doc.get("rounds").asInt() <= ROUNDS, "the turn limit ends the bout: " + doc.get("rounds"));
        Set<String> winners = new HashSet<>(List.of("draw"));
        bout.sides().forEach(side -> winners.add(side.side()));
        assertTrue(winners.contains(doc.get("outcome").get("winner").asText()), doc.get("outcome").toString());
        Set<Integer> ids = new HashSet<>();
        for (JsonNode unit : doc.get("units")) {
            ids.add(unit.get("externalId").asInt());
            assertTrue(unit.get("armorMax").asInt() > 0);
            if (bout.isMultiUnit()) {
                assertEquals(bout.seats().stream().filter(s -> s.externalId() == unit.get("externalId").asInt())
                      .findFirst().orElseThrow().sideId(), unit.get("side").asText());
                assertTrue(unit.has("outRound") && unit.has("kills") && unit.has("killedBy"), unit.toString());
                if (!unit.get("outRound").isNull()) {
                    assertTrue(unit.get("outRound").asInt() <= doc.get("rounds").asInt());
                }
            }
        }
        assertEquals(bout.seats().stream().map(S7ScenarioInput.Seat::externalId).collect(
              java.util.stream.Collectors.toSet()), ids);
        return doc;
    }

    /** build/gateway-s7-multi/: each live bout's result and where its units deployed, for the report. */
    private static void keep(String fixture, String body, Map<Integer, Coords> deployedAt) throws Exception {
        Path dir = Path.of("build", "gateway-s7-multi");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(fixture + ".result.json"), body, StandardCharsets.UTF_8);
        StringBuilder where = new StringBuilder();
        deployedAt.forEach((id, c) -> where.append(id).append(' ').append(c.getBoardNum()).append('\n'));
        Files.writeString(dir.resolve(fixture + ".deployed.txt"), where.toString(), StandardCharsets.UTF_8);
    }
}
