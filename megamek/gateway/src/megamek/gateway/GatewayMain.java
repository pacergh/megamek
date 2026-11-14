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
import java.io.ObjectInputFilter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import megamek.MMConstants;
import megamek.common.game.Game;
import megamek.common.net.marshalling.SanityInputFilter;
import megamek.logging.MMLogger;
import megamek.server.DedicatedServer;
import megamek.server.Server;

/**
 * Entry point of the server-only build: the regular MegaMek dedicated server (started through the unchanged
 * {@link DedicatedServer#start(String[])} path) with the web gateway attached to its authoritative game.
 *
 * <pre>
 * Gateway options (everything else is passed to the dedicated server, e.g. -port 2346 -password x savegame.sav.gz):
 *   --ws-port N        gateway HTTP/WebSocket port (default 8080)
 *   --ws-host H        gateway bind address (default 0.0.0.0)
 *   --scenario FILE    load an MMS scenario into the server after it starts
 *   --bots             with --scenario: first faction = headless watcher, all others = Princess bots (self-playing).
 *                      Without it, Princess takes only the factions the scenario declares as bots (MMS "bot:"),
 *                      and the others are open seats
 *   --rounds N         with --bots: request victory after N rounds (default 0 = play to the end)
 *   --pace MS          with --bots: the watcher waits MS milliseconds in every report phase (default 0)
 *   --loop             with --bots: when a game ends, reload the scenario and play again (demo kiosk mode);
 *                      implies --rounds 20 unless --rounds is given
 *   --scenario-input F a Solaris VII campaign bout: the manager's s7.scenario-input/2 (or /1) document. Its pilot
 *                      line (edge, toughness, initiative, wound penalty) and, from /2, the pilots' special
 *                      abilities are applied to the loaded scenario, and the bout's
 *                      s7.bout-result/3 (/4 for a multi-unit bout) is reported at game end. Defaults to the scenario-input.json beside the
 *                      --scenario file, when there is one; without --scenario, the document's own MMS is loaded
 *   --results-url URL  where to POST the bout result (default: env MEGAMEK_RESULTS_URL); signed with the env
 *                      MEGAMEK_GATEWAY_SECRET. Without both, the result is only written beside the document
 *   --seat-request F   a campaign bout's human seats: the manager's s7.seat-request/1 (default: seat-request.json
 *                      beside the scenario-input). Princess flies every other combatant from the start; each human
 *                      seat opens only with its join token, and watching only with the spectator token, both
 *                      written as s7.seat-grants/1 (seat-grants.json beside the document) once the game is loaded.
 *                      A seat not claimed by the request's join deadline is flown by Princess
 *   --ws-port-offset N gateway port = the dedicated server's -port + N (one gateway per game server)
 *   --unit-art DIR     MegaMek unit icons from this images/units directory of the operator's mm-data (default: env
 *                      MEGAMEK_UNIT_ART_DIR, else data/images/units when it exists). CC BY-NC-SA 4.0 art: served at
 *                      runtime with its attribution, never bundled
 *   --no-unit-art      glyph tokens only
 *   --seat-key KEY     browsers must present KEY to take a player seat (MegaMek has no connection password)
 *   --seat-grace S     keep a seat whose browser went away for S seconds so it can resume (default 120, confirmed 2026-11-10)
 *   --no-seats         browsers cannot take seats (spectating only)
 *   --no-spectators    no omniscient spectator feed (use for double-blind / hidden-unit games); seats only
 *   --demo             gateway only, no engine: publish a hardcoded fake state (transport test)
 * </pre>
 *
 * <p>{@code --rounds} without a watcher (a scenario whose first faction has units, or no {@code --bots}) is the engine's
 * own game turn limit: a game still undecided after N rounds ends in a draw.</p>
 */
public final class GatewayMain {
    private static final MMLogger LOGGER = MMLogger.create(GatewayMain.class);

    private GatewayMain() {}

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        // Same deserialization filter MegaMek.main installs; the in-process bots read server packets.
        ObjectInputFilter.Config.setSerialFilter(new SanityInputFilter());

        int wsPort = GatewayServer.DEFAULT_PORT;
        String wsHost = "0.0.0.0";
        boolean demo = false;
        boolean bots = false;
        int rounds = 0;
        long pace = 0;
        boolean loop = false;
        File scenario = null;
        String seatKey = null;
        long seatGraceMillis = SeatManager.DEFAULT_GRACE_MILLIS;
        boolean seatsEnabled = true;
        boolean spectators = true;
        File scenarioInputFile = null;
        File seatRequestFile = null;
        String resultsUrl = null;
        Integer wsPortOffset = null;
        File unitArtDir = null;
        boolean unitArt = true;
        List<String> serverArgs = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--ws-port" -> wsPort = Integer.parseInt(args[++i]);
                case "--ws-host" -> wsHost = args[++i];
                case "--demo" -> demo = true;
                case "--scenario" -> scenario = new File(args[++i]);
                case "--bots" -> bots = true;
                case "--rounds" -> rounds = Integer.parseInt(args[++i]);
                case "--pace" -> pace = Long.parseLong(args[++i]);
                case "--loop" -> loop = true;
                case "--seat-key" -> seatKey = args[++i];
                case "--seat-grace" -> seatGraceMillis = Long.parseLong(args[++i]) * 1000;
                case "--no-seats" -> seatsEnabled = false;
                case "--no-spectators" -> spectators = false;
                case "--scenario-input" -> scenarioInputFile = new File(args[++i]);
                case "--seat-request" -> seatRequestFile = new File(args[++i]);
                case "--results-url" -> resultsUrl = args[++i];
                case "--unit-art" -> unitArtDir = new File(args[++i]);
                case "--no-unit-art" -> unitArt = false;
                case "--ws-port-offset" -> wsPortOffset = Integer.parseInt(args[++i]);
                default -> serverArgs.add(args[i]);
            }
        }

        // A campaign bout: read and check the manager's document before anything starts, so a bad one fails the
        // launch instead of a running server.
        S7ScenarioInput bout = null;
        S7ResultReporter reporter = null;
        S7Seats.Request seatRequest = null;
        File grantsFile = null;
        File boutFile = S7ScenarioInput.locate(scenario, scenarioInputFile);
        if (boutFile != null) {
            try {
                bout = S7ScenarioInput.read(boutFile);
                if (scenario == null) {
                    scenario = writeEmbeddedScenario(bout);
                } else {
                    bout.checkScenario(scenario);
                }
            } catch (Exception e) {
                LOGGER.fatal("Cannot use {} as an s7.scenario-input document ({}): {}", boutFile,
                      String.join(", ", S7ScenarioInput.CONTRACT_V1, S7ScenarioInput.CONTRACT_V2, S7ScenarioInput.CONTRACT), e.getMessage());
                System.exit(2);
                return;
            }
            if (loop) {
                LOGGER.fatal("--loop cannot replay a campaign bout ({})", bout.boutId());
                System.exit(2);
                return;
            }
            LOGGER.info("Campaign bout {} ({}) from {}", bout.boutId(), bout.title(), boutFile);
            File requestFile = S7Seats.locate(boutFile, seatRequestFile);
            if (requestFile != null) {
                try {
                    seatRequest = S7Seats.read(requestFile, bout);
                } catch (Exception e) {
                    LOGGER.fatal("Cannot use {} as an {} document: {}", requestFile, S7Seats.REQUEST_CONTRACT,
                          e.getMessage());
                    System.exit(2);
                    return;
                }
                if (!seatsEnabled) {
                    LOGGER.fatal("--no-seats, but {} asks for human seats {}", requestFile, seatRequest.factions());
                    System.exit(2);
                    return;
                }
                grantsFile = new File(boutFile.getAbsoluteFile().getParentFile(), S7Seats.GRANTS_FILE);
                LOGGER.info("Human seats requested: {} (join deadline {} s)", seatRequest.factions(),
                      seatRequest.joinDeadlineSeconds());
            }
            reporter = S7ResultReporter.fromEnvironment(System.getenv(), resultsUrl,
                  new File(boutFile.getAbsoluteFile().getParentFile(), RESULT_FILE));
        }
        if (wsPortOffset != null) {
            wsPort = serverPort(serverArgs) + wsPortOffset;
        }

        if (loop && (rounds == 0)) {
            // A unit-less side never loses (e.g. a lone ejected pilot keeps its team alive while bots ignore it), so a
            // kiosk loop needs an upper bound.
            rounds = DEFAULT_LOOP_ROUNDS;
        }

        if (unitArt) {
            installUnitArt(UnitArt.locate(unitArtDir, System.getenv()));
        }

        GatewayServer gateway = new GatewayServer(wsHost, wsPort);
        gateway.setSpectatorsAllowed(spectators);
        gateway.start();
        Runtime.getRuntime().addShutdownHook(new Thread(gateway::close, "Gateway shutdown"));
        if (demo) {
            gateway.publishBoards(Frames.toJson(fakeBoards()));
            gateway.publishSnapshot(Frames.toJson(fakeState()));
            Thread.currentThread().join();
            return;
        }

        DedicatedServer.start(serverArgs.toArray(new String[0]));
        Server server = Server.getServerInstance();
        if (server == null) {
            LOGGER.fatal("Dedicated server did not start; see the log above. Stopping the gateway.");
            gateway.close();
            System.exit(1);
            return;
        }
        LOGGER.info("Dedicated server on port {}; web gateway on port {}", server.getPort(), gateway.port());

        GameBridge bridge = new GameBridge(server, gateway).start();
        Runtime.getRuntime().addShutdownHook(new Thread(bridge::close, "Gateway bridge shutdown"));
        SeatManager seats = null;
        if (seatsEnabled) {
            seats = gateway.newSeatManager(server, seatKey, seatGraceMillis);
            Runtime.getRuntime().addShutdownHook(new Thread(seats::close, "Gateway seats shutdown"));
        }

        if (scenario != null) {
            ScenarioSeeder seeder = new ScenarioSeeder(server);
            seeder.setNoRetreat(bout != null);
            Consumer<Game> prepare = prepareGame(bout, bots, rounds);
            int gameNumber = 0;
            do {
                gameNumber++;
                LOGGER.info("Starting scenario game #{}", gameNumber);
                Game game = seeder.load(scenario, prepare);
                if (bout != null) {
                    new S7Bout(bout, reporter).attach(game);
                }
                bridge.syncNow();
                if (seatRequest != null) {
                    S7SeatFallback fallback = openHumanSeats(seatRequest, bout, game, server, gateway, seats, seeder,
                          spectators, grantsFile);
                    Runtime.getRuntime().addShutdownHook(new Thread(fallback::close, "Gateway seat fallback"));
                    break;
                }
                if (!bots) {
                    List<String> declared = seeder.connectDeclaredBots();
                    if (!declared.isEmpty()) {
                        LOGGER.info("Princess plays the scenario's bot factions {}; the others are open seats",
                              declared);
                    }
                    break;
                }
                seeder.connectBots(rounds, pace);
                if (loop) {
                    waitForGameOver(server);
                    seeder.disconnectClients();
                    Thread.sleep(LOOP_PAUSE_MILLIS);
                }
            } while (loop);
        }
        Thread.currentThread().join();
    }

    /**
     * A bout's human seats, once its game is loaded: issue the join and spectator tokens, close the seats and the
     * omniscient feed to anyone without them, give Princess every other combatant, arm the join deadline, and only
     * then publish the grants for the manager (so every token in the file already works).
     */
    static S7SeatFallback openHumanSeats(S7Seats.Request request, S7ScenarioInput bout, Game game, Server server,
          GatewayServer gateway, SeatManager seats, ScenarioSeeder seeder, boolean spectators, File grantsFile)
          throws Exception {
        S7Seats.Grants grants = S7Seats.issue(request, bout, game, spectators, Instant.now(), new SecureRandom());
        seats.setGrants(grants);
        gateway.setSpectatorToken(grants.spectatorToken());
        List<String> princess = seeder.connectPrincessExcept(request.factions());
        LOGGER.info("Princess flies {}; human seats {} wait for their join links until {}", princess,
              grants.seats().stream().map(S7Seats.Grant::faction).toList(), grants.joinDeadline());
        // E4: the manager's "Start now" lands beside the grants; a stale one from an earlier launch never counts.
        File startFile = new File(grantsFile.getAbsoluteFile().getParentFile(), S7Seats.START_FILE);
        java.nio.file.Files.deleteIfExists(startFile.toPath());
        S7SeatFallback fallback = new S7SeatFallback(grants, seats, server, seeder::connectPrincessFor, startFile)
              .start(Instant.now());
        S7Seats.write(grants, grantsFile);
        LOGGER.info("Seat grants written to {}", grantsFile);
        return fallback;
    }

    /**
     * What the gateway sets on a freshly loaded game: a campaign bout's board and deployment zones (a multi-unit
     * bout's), its pilot lines and SPAs, and the round limit as
     * the engine's game turn limit when no watcher will ask for victory.
     */
    static Consumer<Game> prepareGame(S7ScenarioInput bout, boolean bots, int rounds) {
        return game -> {
            if (bout != null) {
                S7Boards.apply(game, bout).forEach(line -> LOGGER.info("Arena: {}", line));
                S7PilotLine.apply(game, bout).forEach(line -> LOGGER.info("Pilot line: {}", line));
                S7PilotSpas.apply(game, bout).forEach(line -> LOGGER.info("Pilot SPAs: {}", line));
            }
            if ((rounds > 0) && !(bots && ScenarioSeeder.hasWatcherSlot(game))) {
                ScenarioSeeder.limitRounds(game, rounds);
                LOGGER.info("Game turn limit: {} rounds", rounds);
            }
        };
    }

    /** The document's own MMS, for a launch with only --scenario-input; written to a temporary file. */
    private static File writeEmbeddedScenario(S7ScenarioInput bout) throws IOException {
        if ((bout.mms() == null) || bout.mms().isBlank()) {
            throw new IllegalArgumentException("The document has no MMS and no --scenario was given");
        }
        Path file = Files.createTempFile("s7-bout-", ".mms");
        file.toFile().deleteOnExit();
        Files.writeString(file, bout.mms(), StandardCharsets.UTF_8);
        return file.toFile();
    }

    /** Turns MegaMek's unit icons on from the operator's art directory; without one, the client draws glyphs. */
    private static void installUnitArt(File dir) {
        if (dir == null) {
            LOGGER.info("No unit art directory (--unit-art / {}): glyph tokens only", UnitArt.ENV_DIR);
            return;
        }
        try {
            UnitArt art = UnitArt.load(dir);
            UnitArt.install(art);
            LOGGER.info("Unit icons from {} ({}, {} credited artists; attribution at {})", art.directory(),
                  UnitArt.LICENSE, art.credits().size(), UnitArt.CREDITS_PATH);
        } catch (IOException e) {
            LOGGER.warn("Unit art off: {}", e.getMessage());
        }
    }

    /** The dedicated server's -port argument, or MegaMek's default port. */
    static int serverPort(List<String> serverArgs) {
        int index = serverArgs.indexOf("-port");
        if ((index >= 0) && (index + 1 < serverArgs.size())) {
            return Integer.parseInt(serverArgs.get(index + 1));
        }
        return MMConstants.DEFAULT_PORT;
    }

    /** Where a campaign bout's s7.bout-result/3 (or /4) document is written, beside its scenario-input.json. */
    static final String RESULT_FILE = "bout-result.json";

    private static final long LOOP_PAUSE_MILLIS = 8000;
    private static final int DEFAULT_LOOP_ROUNDS = 20;
    private static final long GAME_TIMEOUT_MILLIS = 60L * 60 * 1000;

    /** A finished game is reset to the lobby by the server; a hung one is abandoned after an hour. */
    private static void waitForGameOver(Server server) throws InterruptedException {
        long deadline = System.currentTimeMillis() + GAME_TIMEOUT_MILLIS;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(1000);
            if (server.getGame().getPhase().isLounge()) {
                LOGGER.info("Scenario game over");
                return;
            }
        }
        LOGGER.warn("Scenario game did not finish within the timeout; restarting it");
    }

    /** SPIKE: a hardcoded board frame in the protocol shape, used only to prove the transport. */
    static Map<String, Object> fakeBoards() {
        List<Map<String, Object>> hexes = new ArrayList<>();
        for (int y = 0; y < 17; y++) {
            for (int x = 0; x < 16; x++) {
                hexes.add(Map.of("x", x, "y", y, "elevation", (x + y) % 3 == 0 ? 1 : 0,
                      "terrain", (x * y) % 7 == 3 ? List.of("woods:1") : List.of()));
            }
        }
        Map<String, Object> frame = new LinkedHashMap<>();
        frame.put("type", "board");
        frame.put("schemaVersion", ViewModelBuilder.SCHEMA_VERSION);
        frame.put("gameId", "fake");
        frame.put("revision", 1);
        frame.put("boards", List.of(Map.of("id", 0, "name", "Fake", "width", 16, "height", 17, "hexes", hexes)));
        return frame;
    }

    /** SPIKE: a hardcoded (partial) state frame, used only to prove the transport. */
    static Map<String, Object> fakeState() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("type", "state");
        state.put("gameId", "fake");
        state.put("phase", "movement");
        state.put("round", 1);
        state.put("activePlayer", "Alice");
        state.put("boardRevision", 1);
        state.put("boards", List.of(Map.of("id", 0, "name", "Fake", "width", 16, "height", 17)));
        state.put("units", List.of(
              Map.of("id", 1, "name", "Rifleman RFL-3N", "owner", "Alice", "pos", Map.of("x", 4, "y", 12),
                    "facing", 0, "armorRemaining", 84, "armorMax", 112, "internalRemaining", 60, "internalMax", 60,
                    "heat", 6),
              Map.of("id", 2, "name", "Marauder MAD-3R", "owner", "Bob", "pos", Map.of("x", 10, "y", 3),
                    "facing", 3, "armorRemaining", 184, "armorMax", 184, "internalRemaining", 115,
                    "internalMax", 115, "heat", 0)));
        state.put("log", List.of(Map.of("round", 1, "text", "Fake frame: transport check")));
        return state;
    }
}
