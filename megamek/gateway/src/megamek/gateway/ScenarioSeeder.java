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
import java.util.function.Consumer;

import jakarta.annotation.Nullable;
import megamek.client.AbstractClient;
import megamek.client.HeadlessClient;
import megamek.client.bot.AIType;
import megamek.client.bot.BotClient;
import megamek.client.bot.BotFactory;
import megamek.client.bot.princess.BehaviorSettings;
import megamek.client.bot.princess.BehaviorSettingsFactory;
import megamek.client.bot.princess.PrincessException;
import megamek.common.Player;
import megamek.common.enums.GamePhase;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.game.Game;
import megamek.common.game.IGame;
import megamek.common.jacksonAdapters.BotParser;
import megamek.common.loaders.MekSummaryCache;
import megamek.common.options.OptionsConstants;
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
 * and spectators see it move. A scenario whose first faction has units (e.g. a campaign bout) has no watcher slot:
 * Princess then plays every faction. Without bots the factions stay open seats for Java clients to join by player
 * name, except those the scenario declares as bots ({@link #connectDeclaredBots}).</p>
 */
public final class ScenarioSeeder {
    private static final MMLogger LOGGER = MMLogger.create(ScenarioSeeder.class);

    private static final int CONNECT_RETRY_LIMIT = 250;
    private static final int CONNECT_RETRY_SLEEP_MILLIS = 50;

    private final Server server;
    private final List<AbstractClient> clients = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final ScheduledExecutorService pacer = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Gateway watcher pacing");
        thread.setDaemon(true);
        return thread;
    });
    private Scenario scenario;
    private Game game;
    private boolean noRetreat;

    public ScenarioSeeder(Server server) {
        this.server = server;
    }

    public Game load(File scenarioFile) throws Exception {
        return load(scenarioFile, null);
    }

    /**
     * @param prepare runs on the freshly created game before the server gets it (nobody can see or play it yet):
     *                crew values and game options a lobby would otherwise set
     */
    public Game load(File scenarioFile, @Nullable Consumer<Game> prepare) throws Exception {
        MekSummaryCache.getInstance();
        scenario = new ScenarioLoader(scenarioFile).load();
        IGame loaded = scenario.createGame();
        if (!(loaded instanceof Game totalWarfareGame)) {
            throw new IllegalArgumentException("Only Total Warfare scenarios are supported: " + scenarioFile);
        }
        game = totalWarfareGame;
        // 0.9: MMS v2 has no minefields yet; the gateway reads its own minefields: block (see ScenarioMinefields).
        ScenarioMinefields.seed(scenarioFile, game);
        if (prepare != null) {
            prepare.accept(game);
        }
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
        if (!hasWatcherSlot(game)) {
            // Nobody to pace the report phases or ask for victory: the round limit is the engine's game turn limit,
            // set on the game when it was loaded (see limitRounds).
            if (paceMillis > 0) {
                LOGGER.warn("--pace needs a unit-less first faction for the watcher; playing at full speed");
            }
            LOGGER.info("The first faction has units: Princess plays every faction");
            connectPrincess(players);
            return;
        }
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

        connectPrincess(players.subList(1, players.size()));
    }

    /**
     * Without bots for every faction: Princess takes only the factions the scenario itself declares as bots (an MMS
     * {@code bot:} block, whose behavior she plays), and every other faction stays an open seat for a human. A Solaris
     * VII training bout uses this for "human vs Princess", and declares both sides for a bout that plays itself.
     *
     * @return the factions Princess took, in player order
     */
    public List<String> connectDeclaredBots() throws Exception {
        List<Player> declared = game.getPlayersList().stream()
              .filter(player -> scenario.hasBotInfo(player.getName()))
              .sorted(Comparator.comparingInt(Player::getId))
              .toList();
        connectPrincess(declared);
        return declared.stream().map(Player::getName).toList();
    }

    /**
     * A bout with human seats ({@link S7Seats}): Princess takes every faction except those, at once, whatever the
     * scenario or {@code --bots} says. The human factions wait for their players (or {@link S7SeatFallback}).
     *
     * @return the factions Princess took, in player order
     */
    public List<String> connectPrincessExcept(java.util.Set<String> humanFactions) throws Exception {
        List<Player> others = game.getPlayersList().stream()
              .filter(player -> !humanFactions.contains(player.getName()))
              .sorted(Comparator.comparingInt(Player::getId))
              .toList();
        connectPrincess(others);
        return others.stream().map(Player::getName).toList();
    }

    /** Princess takes this one faction now (a human seat nobody flies). */
    public void connectPrincessFor(String faction) throws Exception {
        Player slot = game.getPlayersList().stream().filter(player -> player.getName().equals(faction)).findFirst()
              .orElseThrow(() -> new IllegalArgumentException("No faction " + faction + " in the game"));
        connectPrincess(List.of(slot));
    }

    private void connectPrincess(List<Player> slots) throws Exception {
        for (Player slot : slots) {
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

    /**
     * Arena play: the scenario's bots (those it gives no behavior of their own) never withdraw from the map. Princess'
     * default behavior retreats a crippled unit off the nearest edge, which in a Solaris arena is not an exit.
     */
    public void setNoRetreat(boolean noRetreat) {
        this.noRetreat = noRetreat;
    }

    private BehaviorSettings behaviorFor(String playerName) throws PrincessException {
        if (scenario.hasBotInfo(playerName)
              && scenario.getBotInfo(playerName) instanceof BotParser.PrincessRecord record) {
            return record.behaviorSettings();
        }
        BehaviorSettings behavior = BehaviorSettingsFactory.getInstance().DEFAULT_BEHAVIOR;
        if (noRetreat) {
            behavior = behavior.getCopy();
            behavior.setForcedWithdrawal(false);
            behavior.setAutoFlee(false);
        }
        return behavior;
    }

    /** True when the first faction (lowest player id) has no units: the watcher's slot in a bot game. */
    public static boolean hasWatcherSlot(Game game) {
        return game.getPlayersList().stream()
              .min(Comparator.comparingInt(Player::getId))
              .map(first -> game.getPlayerEntities(first, false).isEmpty())
              .orElse(false);
    }

    /**
     * Ends the game after this many rounds through the engine's own game turn limit: unless a side has won by then,
     * the victory check calls it a draw. For games without a watcher to ask for victory (see {@link #connectBots}).
     * Call on a game nobody plays yet (a {@link #load} preparation step).
     */
    public static void limitRounds(Game game, int rounds) {
        game.getOptions().getOption(OptionsConstants.VICTORY_USE_GAME_TURN_LIMIT).setValue(true);
        game.getOptions().getOption(OptionsConstants.VICTORY_GAME_TURN_LIMIT).setValue(rounds);
        game.getOptions().getOption(OptionsConstants.VICTORY_CHECK_VICTORY).setValue(true);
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
