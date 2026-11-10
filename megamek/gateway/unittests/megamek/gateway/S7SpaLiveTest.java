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
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ObjectInputFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import megamek.MMConstants;
import megamek.common.Report;
import megamek.common.enums.GamePhase;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.common.options.OptionsConstants;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A real campaign bout under {@code s7.scenario-input/2}: the manager's sample (Kai Vance, a Marksman with Sniper,
 * against Dex Orlov, a Gladiator without it) loaded by the gateway, played by Princess on both sides on a real server,
 * and its result reported. Then the proof that an exported SPA is live in the engine: every weapon attack's "needs N"
 * report carries the engine's own to-hit breakdown, and in it Kai's range modifiers are halved (medium +1, long +2)
 * while Dex's are the standard +2 / +4. The attack breakdowns are kept under build/gateway-s7-spa/ for the record.
 */
class S7SpaLiveTest {

    static {
        try {
            ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());
        } catch (IllegalStateException alreadySet) {
            // another test in this JVM installed it
        }
    }

    private static final int ROUNDS = 8;
    private static final long[] FAST = { 200, 500 };
    /** The engine's "needs N" report for a weapon attack (its data carries the to-hit breakdown). */
    private static final int NEEDS = 3150;
    private static final Pattern RANGE = Pattern.compile("([+-]) (\\d+) \\((medium|long) range\\)");

    @TempDir
    Path temp;

    record Shot(int round, int attacker, String range, int modifier, String breakdown) {}

    @Test
    void aMarksmansSniperIsLiveInARealBout() throws Exception {
        Path mms = temp.resolve("scenario.mms");
        Files.copy(S7ScenarioInputTest.SAMPLE_V2_MMS.toPath(), mms);
        Files.copy(S7ScenarioInputTest.SAMPLE_V2_INPUT.toPath(), temp.resolve(S7ScenarioInput.SIDECAR_NAME));
        S7ScenarioInput bout = S7ScenarioInput.read(S7ScenarioInput.locate(mms.toFile(), null));
        bout.checkScenario(mms.toFile());
        assertEquals(S7ScenarioInput.CONTRACT_V2, bout.contract());

        int port = new Random().nextInt(MMConstants.MIN_PORT_FOR_QUICK_GAME, MMConstants.MAX_PORT);
        Server server = new Server(null, port, new TWGameManager(), false, "", null, true);
        S7ResultReporterTest.MockEndpoint endpoint = new S7ResultReporterTest.MockEndpoint(
              S7ResultReporterTest.SECRET, () -> 200);
        ScenarioSeeder seeder = new ScenarioSeeder(server);
        Game game;
        AtomicReference<List<Shot>> atVictory = new AtomicReference<>();
        try (S7ResultReporter reporter = new S7ResultReporter(endpoint.uri(), S7ResultReporterTest.SECRET,
              temp.resolve(GatewayMain.RESULT_FILE).toFile(), FAST)) {
            seeder.setNoRetreat(true);
            Consumer<Game> prepare = GatewayMain.prepareGame(bout, true, ROUNDS).andThen(
                  g -> g.getOptions().getOption(OptionsConstants.BASE_MAX_NUMBER_ROUND_SAVES).setValue(0));
            seeder.load(mms.toFile(), prepare);
            game = (Game) server.getGame();
            S7Bout s7 = new S7Bout(bout, reporter).attach(game);
            // The server resets its game to the lobby after the bout, so read the reports at the victory phase.
            Game played = game;
            game.addGameListener(new GameListenerAdapter() {
                @Override
                public void gamePhaseChange(GamePhaseChangeEvent event) {
                    if ((event.getNewPhase() == GamePhase.VICTORY) && (atVictory.get() == null)) {
                        atVictory.set(rangedShots(played));
                    }
                }
            });

            // Before anyone connects: the server's own game has the SPAs and the fusion options.
            assertTrue(game.getOptions().booleanOption(OptionsConstants.RPG_PILOT_ADVANTAGES));
            assertTrue(game.getEntity(101).hasAbility(OptionsConstants.GUNNERY_SNIPER));
            assertFalse(game.getEntity(201).hasAbility(OptionsConstants.GUNNERY_SNIPER));
            assertTrue(game.getEntity(201).hasAbility(OptionsConstants.PILOT_MELEE_SPECIALIST));

            seeder.connectBots(ROUNDS, 0);
            assertEquals(S7ResultReporter.Delivery.POSTED, s7.delivery().get(8, TimeUnit.MINUTES));
        } finally {
            seeder.disconnectClients();
            server.die();
            endpoint.close();
        }
        assertEquals(1, endpoint.received.size());
        assertTrue(endpoint.received.getFirst().signatureValid());

        List<Shot> shots = atVictory.get();
        assertTrue(shots != null, "the bout reached its victory phase");
        keep(shots, endpoint.received.getFirst().body());
        List<Shot> kai = shots.stream().filter(s -> s.attacker() == 101).toList();
        List<Shot> dex = shots.stream().filter(s -> s.attacker() == 201).toList();
        assertFalse(kai.isEmpty(), "Kai fired at medium or long range in " + ROUNDS + " rounds: " + shots);
        for (Shot shot : kai) {
            assertEquals(shot.range().equals("medium") ? 1 : 2, shot.modifier(), "Sniper halves it: " + shot);
        }
        for (Shot shot : dex) {
            assertEquals(shot.range().equals("medium") ? 2 : 4, shot.modifier(), "no Sniper: " + shot);
        }
    }

    /** Every weapon attack at medium or long range, from the server's reports, with its range modifier. */
    private static List<Shot> rangedShots(Game game) {
        List<Shot> shots = new ArrayList<>();
        for (int round = 0; round <= game.getCurrentRound(); round++) {
            List<Report> reports = game.getReports(round);
            if (reports == null) {
                continue;
            }
            for (Report report : reports) {
                if (report.messageId != NEEDS) {
                    continue;
                }
                String text = report.text();
                Matcher m = RANGE.matcher(text);
                while (m.find()) {
                    int value = Integer.parseInt(m.group(2)) * (m.group(1).equals("-") ? -1 : 1);
                    shots.add(new Shot(round, report.subject, m.group(3), value, breakdown(text)));
                }
            }
        }
        return shots;
    }

    private static String breakdown(String text) {
        int at = text.indexOf(Report.TOOLTIP_LINK);
        return (at < 0) ? text : text.substring(at + Report.TOOLTIP_LINK.length()).replaceAll("[\"'>].*$", "");
    }

    /** build/gateway-s7-spa/: the attack breakdowns and the result, the record of the run. */
    private static void keep(List<Shot> shots, String result) throws Exception {
        Path dir = Path.of("build", "gateway-s7-spa");
        Files.createDirectories(dir);
        StringBuilder out = new StringBuilder();
        for (Shot shot : shots) {
            out.append(String.format("round %d, unit %d (%s), %s range %+d: %s%n", shot.round(), shot.attacker(),
                  shot.attacker() == 101 ? "Kai, Sniper" : "Dex", shot.range(), shot.modifier(), shot.breakdown()));
        }
        Files.writeString(dir.resolve("ranged-attacks.txt"), out.toString(), StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("bout-result.json"), result, StandardCharsets.UTF_8);
    }
}
