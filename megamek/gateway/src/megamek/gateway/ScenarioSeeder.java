package megamek.gateway;

import static megamek.MMConstants.LOCALHOST_IP;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import megamek.client.AbstractClient;
import megamek.client.HeadlessClient;
import megamek.client.bot.AIType;
import megamek.client.bot.BotClient;
import megamek.client.bot.BotFactory;
import megamek.client.bot.princess.BehaviorSettings;
import megamek.client.bot.princess.BehaviorSettingsFactory;
import megamek.common.Player;
import megamek.common.enums.GamePhase;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.game.Game;
import megamek.common.game.IGame;
import megamek.common.jacksonAdapters.BotParser;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.scenario.Scenario;
import megamek.common.scenario.ScenarioLoader;
import megamek.logging.MMLogger;
import megamek.server.Server;
import megamek.server.totalWarfare.TWGameManager;

/**
 * Seeds a running dedicated server with an MMS scenario, the same way {@code megamek.utilities.ScenarioGameRunner}
 * does for its private server: load, {@code createGame()}, {@code server.setGame}, apply scenario damage.
 *
 * <p>With bots enabled, the first faction is taken by a unit-less {@link HeadlessClient} "watcher" (it acknowledges
 * the report phases so the game never waits on it) and every other faction by a Princess bot, so the game plays itself
 * and spectators see it move. Without bots the factions stay open seats for Java clients to join by player name.</p>
 */
public final class ScenarioSeeder {
    private static final MMLogger LOGGER = MMLogger.create(ScenarioSeeder.class);

    private static final int CONNECT_RETRY_LIMIT = 250;
    private static final int CONNECT_RETRY_SLEEP_MILLIS = 50;

    private final Server server;
    private final List<AbstractClient> clients = new ArrayList<>();
    private final ScheduledExecutorService pacer = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway watcher pacing");
        thread.setDaemon(true);
        return thread;
    });
    private Scenario scenario;
    private Game game;

    public ScenarioSeeder(Server server) {
        this.server = server;
    }

    public Game load(File scenarioFile) throws Exception {
        MekSummaryCache.getInstance();
        scenario = new ScenarioLoader(scenarioFile).load();
        IGame loaded = scenario.createGame();
        if (!(loaded instanceof Game totalWarfareGame)) {
            throw new IllegalArgumentException("Only Total Warfare scenarios are supported: " + scenarioFile);
        }
        game = totalWarfareGame;
        TWGameManager gameManager = (TWGameManager) server.getGameManager();
        Exception[] failure = new Exception[1];
        server.runUnderServerLock(() -> {
            try {
                server.setGame(game);
                scenario.applyDamage(gameManager);
                gameManager.calculatePlayerInitialCounts();
            } catch (Exception e) {
                failure[0] = e;
            }
        });
        if (failure[0] != null) {
            throw failure[0];
        }
        LOGGER.info("Loaded scenario '{}' with players {}", scenario.getName(),
              game.getPlayersList().stream().map(Player::getName).toList());
        return game;
    }

    /**
     * Connects the watcher and bots.
     *
     * @param roundsLimit after this many rounds the watcher asks for /victory; 0 lets the game run to its end
     * @param paceMillis  how long the watcher waits before acknowledging each report phase. The server cannot leave
     *                    a report phase until every player is done, so this paces a bot-vs-bot game for human
     *                    spectators without touching the engine. 0 = full speed.
     */
    public void connectBots(int roundsLimit, long paceMillis) throws Exception {
        List<Player> players = new ArrayList<>(game.getPlayersList());
        players.sort(Comparator.comparingInt(Player::getId));
        Player watcherSlot = players.getFirst();

        HeadlessClient watcher = new HeadlessClient(watcherSlot.getName(), LOCALHOST_IP, server.getPort());
        watcher.getGame().addGameListener(new GameListenerAdapter() {
            private int completedRounds;

            @Override
            public void gamePhaseChange(GamePhaseChangeEvent event) {
                GamePhase newPhase = event.getNewPhase();
                if (newPhase == GamePhase.END_REPORT) {
                    completedRounds++;
                    if ((roundsLimit > 0) && (completedRounds >= roundsLimit)) {
                        LOGGER.info("Round limit {} reached; requesting victory", roundsLimit);
                        watcher.sendChat("/victory");
                    }
                }
                if (newPhase.isReport()) {
                    if (paceMillis > 0) {
                        // The server pre-marks unit-less players as done, so first withdraw that, then re-confirm
                        // later. Best effort: bots that answer before this packet lands still advance the phase.
                        watcher.sendDone(false);
                        pacer.schedule(() -> watcher.sendDone(true), paceMillis, TimeUnit.MILLISECONDS);
                    } else {
                        watcher.sendDone(true);
                    }
                }
            }
        });
        clients.add(watcher);
        if (!watcher.connect()) {
            throw new IllegalStateException("Watcher failed to connect to the local server");
        }
        waitFor(watcher.getName(), () -> watcher.getLocalPlayer() != null);

        for (Player slot : players.subList(1, players.size())) {
            BotClient bot = BotFactory.createBot(aiTypeFor(slot.getName()), slot.getName(), LOCALHOST_IP,
                  server.getPort(), behaviorFor(slot.getName()));
            clients.add(bot);
            if (!bot.connect()) {
                throw new IllegalStateException("Bot failed to connect for player " + slot.getName());
            }
            waitFor(bot.getName(), () -> bot.getLocalPlayer() != null);
            bot.sendPlayerInfo();
            LOGGER.info("Connected Princess for {}", slot.getName());
        }
    }

    private BehaviorSettings behaviorFor(String playerName) {
        if (scenario.hasBotInfo(playerName)
              && scenario.getBotInfo(playerName) instanceof BotParser.PrincessRecord record) {
            return record.behaviorSettings();
        }
        return BehaviorSettingsFactory.getInstance().DEFAULT_BEHAVIOR;
    }

    private AIType aiTypeFor(String playerName) {
        if (scenario.hasBotInfo(playerName)
              && scenario.getBotInfo(playerName) instanceof BotParser.PrincessRecord record) {
            return record.aiType();
        }
        return AIType.PRINCESS;
    }

    private static void waitFor(String clientName, BooleanSupplier connected) throws InterruptedException {
        int retries = 0;
        while (!connected.getAsBoolean() && (retries++ < CONNECT_RETRY_LIMIT)) {
            Thread.sleep(CONNECT_RETRY_SLEEP_MILLIS);
        }
        if (!connected.getAsBoolean()) {
            throw new IllegalStateException("Client " + clientName + " did not receive its player slot");
        }
    }

    public void disconnectClients() {
        for (AbstractClient client : clients) {
            try {
                client.die();
            } catch (Exception e) {
                LOGGER.warn("Failed to disconnect {}: {}", client.getName(), e.getMessage());
            }
        }
        clients.clear();
    }
}
