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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import megamek.common.options.OptionsConstants;
import megamek.gateway.LiveGameHarness.Browser;
import megamek.gateway.LiveGameHarness.Player;

/**
 * P4 + P5: a campaign bout with human seats played to its end on a real dedicated server. Each human is a browser on
 * its own join token ({@link SeatPilot}: deploys and acts only through its seat's commands); Princess flies every
 * other combatant; a third browser opens the watch link and follows the whole bout read-only (every command it tries
 * is refused). The result must come back signed as the right contract ({@code s7.bout-result/3} for a duel,
 * {@code /2} for a team bout) with every combatant. Records go to build/gateway-s7-seats/ for the report.
 * {@code -Ps7SeatRounds=N} sets the turn limit (default 10). One live game per test class (S7*SeatsLiveTest).
 */
final class S7SeatedLiveBouts {

    static final int ROUNDS = Integer.getInteger("s7SeatRounds", 10);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private S7SeatedLiveBouts() {}

    record Played(JsonNode result, List<SeatPilot> pilots, int watcherStates, Set<String> watcherPhases,
          int watcherRefusals, List<String> princess) {}

    static Played play(Path temp, String fixture, List<String> humans) throws Exception {
        try (S7SeatedBout live = new S7SeatedBout(temp, fixture, humans, 600, 120_000, ROUNDS, game ->
              game.getOptions().getOption(OptionsConstants.ADVANCED_GROUND_MOVEMENT_EJECTED_PILOTS_FLEE)
                    .setValue(true))) {
            // The watcher: the read-only omniscient view, from the watch link.
            Browser watcher = live.watcher();
            JsonNode hello = watcher.awaitType("hello", 10);
            assertTrue(hello.get("spectators").asBoolean(), hello.toString());

            // Each human on their own join link.
            List<SeatPilot> pilots = new ArrayList<>();
            for (String faction : humans) {
                S7Seats.Grant grant = live.grant(faction);
                Browser browser = live.seatBrowser();
                browser.awaitType("hello", 10);
                JsonNode joined = browser.join(faction, grant.token());
                assertEquals("joined", joined.path("type").asText(), faction + ": " + joined);
                assertEquals(grant.playerId(), joined.get("playerId").asInt());
                pilots.add(new SeatPilot(faction, new Player(browser, grant.playerId(), grant.unitId())));
            }
            List<String> princess = live.bout.seats().stream().map(s -> s.combatant().faction())
                  .filter(f -> !humans.contains(f)).toList();

            int refusals = 0;
            int states = 0;
            Set<String> phases = new TreeSet<>();
            JsonNode last = null;
            boolean tried = false;
            long deadline = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(14);
            while ((System.currentTimeMillis() < deadline) && !live.s7.delivery().isDone()) {
                for (SeatPilot pilot : pilots) {
                    pilot.step();
                }
                JsonNode f;
                while ((f = watcher.frames.poll()) != null) {
                    if ("state".equals(f.path("type").asText())) {
                        states++;
                        last = f;
                        phases.add(f.get("round").asInt() + ":" + f.get("phase").asText());
                    }
                    if ("error".equals(f.path("type").asText()) && "read-only".equals(f.path("code").asText())) {
                        refusals++;
                    }
                }
                // Mid-bout, the watcher tries to fly someone's 'Mech: refused, every time.
                if (!tried && (last != null) && "movement".equals(last.path("phase").asText())) {
                    tried = true;
                    for (int unit : List.of(live.grants.seats().getFirst().unitId(), live.bout.seats().getLast()
                          .externalId())) {
                        watcher.send("{\"type\":\"move\",\"unitId\":" + unit + "}");
                        watcher.send("{\"type\":\"pass\",\"unitId\":" + unit + "}");
                    }
                    watcher.send("{\"type\":\"done\"}");
                }
            }
            assertEquals(S7ResultReporter.Delivery.POSTED, live.s7.delivery().get(1, TimeUnit.MINUTES),
                  "the bout ended and its result was posted");
            // The watcher saw the end too.
            JsonNode end = watcher.await(f -> "state".equals(f.path("type").asText())
                  && "victory".equals(f.path("phase").asText()), 30);
            if (end != null) {
                states++;
                phases.add(end.get("round").asInt() + ":victory");
            }
            Thread.sleep(500);
            for (JsonNode f; (f = watcher.frames.poll()) != null; ) {
                if ("error".equals(f.path("type").asText()) && "read-only".equals(f.path("code").asText())) {
                    refusals++;
                }
            }
            assertTrue(tried, "the watcher tried to act during the bout");
            assertEquals(5, refusals, "every command from the watch link refused");
            assertEquals(List.of(), live.fallback.takenOver(), "both humans kept their seats");

            assertEquals(1, live.endpoint.received.size());
            S7ResultReporterTest.MockEndpoint.Request request = live.endpoint.received.getFirst();
            assertTrue(request.signatureValid());
            JsonNode result = MAPPER.readTree(request.body());
            assertEquals(live.bout.isMultiUnit() ? "s7.bout-result/4" : "s7.bout-result/3",
                  result.get("contract").asText());
            Set<Integer> ids = new HashSet<>();
            result.get("units").forEach(u -> ids.add(u.get("externalId").asInt()));
            assertEquals(new HashSet<>(live.bout.seats().stream().map(S7ScenarioInput.Seat::externalId).toList()), ids,
                  "per-combatant detail for every combatant");
            Played played = new Played(result, pilots, states, phases, refusals, princess);
            keep(fixture, request.body(), played, live);
            return played;
        }
    }

    /** build/gateway-s7-seats/: the result and a summary of who flew what, for the report. */
    private static void keep(String fixture, String body, Played played, S7SeatedBout live) throws Exception {
        Path dir = Path.of("build", "gateway-s7-seats");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(fixture + ".result.json"), body, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve(fixture + ".seat-grants.json"),
              Files.readString(live.grantsFile.toPath()).replaceAll("(\"(token|spectatorToken)\" : \"[a-z]+-(\\d+-)?)[^\"]+",
                    "$1…"), StandardCharsets.UTF_8);
        StringBuilder s = new StringBuilder();
        s.append("bout ").append(live.bout.boutId()).append(" (").append(live.bout.format()).append(") on ")
              .append(live.bout.board()).append('\n');
        for (SeatPilot p : played.pilots()) {
            s.append("human  ").append(p.faction).append(" (unit ").append(p.seat.unitId).append("): ")
                  .append(p.orders()).append(" orders - deploy ").append(p.deployments).append(", move ")
                  .append(p.moves).append(", fire ").append(p.volleys).append(", physical ").append(p.physicals)
                  .append(", pass ").append(p.passes).append("; Done pressed again ").append(p.nudges)
                  .append(" time(s) when its view stood still").append('\n');
        }
        played.princess().forEach(f -> s.append("Princess ").append(f).append('\n'));
        s.append("watcher: ").append(played.watcherStates()).append(" state frames across ")
              .append(played.watcherPhases().size()).append(" round:phase steps; ").append(played.watcherRefusals())
              .append(" commands refused (read-only)\n");
        s.append("result: ").append(played.result().get("contract").asText()).append(", winner ")
              .append(played.result().get("outcome").get("winner").asText()).append(" by ")
              .append(played.result().get("outcome").get("reason").asText()).append(" in round ")
              .append(played.result().get("rounds").asInt()).append('\n');
        played.result().get("units").forEach(u -> s.append("  ").append(u).append('\n'));
        Files.writeString(dir.resolve(fixture + ".summary.txt"), s.toString(), StandardCharsets.UTF_8);
    }

    /** The common checks: both humans really played (deployed and acted), the watcher followed the bout. */
    static void assertPlayed(Played played) {
        for (SeatPilot p : played.pilots()) {
            assertTrue(p.deployments >= 1, p.faction + " deployed from their own seat");
            assertTrue(p.moves + p.volleys >= 2, p.faction + " acted from their own seat: " + p.orders());
        }
        assertTrue(played.watcherStates() > 20, "the watcher followed the bout live: " + played.watcherStates());
        assertTrue(played.watcherPhases().stream().anyMatch(p -> p.endsWith(":firing")), played.watcherPhases()
              .toString());
        assertNotNull(played.result().get("outcome"));
    }
}
