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

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import megamek.common.event.GameEvent;
import megamek.common.event.GameListenerAdapter;
import megamek.common.event.GamePhaseChangeEvent;
import megamek.common.event.GameTurnChangeEvent;
import megamek.common.event.board.GameBoardChangeEvent;
import megamek.common.event.board.GameBoardNewEvent;
import megamek.common.event.entity.GameEntityChangeEvent;
import megamek.common.event.entity.GameEntityNewEvent;
import megamek.common.event.entity.GameEntityRemoveEvent;
import megamek.common.event.player.GamePlayerChangeEvent;
import megamek.common.game.Game;
import megamek.logging.MMLogger;
import megamek.server.Server;

/**
 * Connects a {@link Game} to a {@link Feed}: a {@link GameListenerAdapter} on the game marks the state dirty on every
 * relevant event, and a single background thread builds a fresh snapshot shortly afterwards (debounced, so the burst
 * of entity updates that a single packet causes yields one frame), reading the game while its {@link GameSource} holds
 * it still. Identical consecutive snapshots are not re-sent.
 *
 * <p>Two kinds of source exist: the server's authoritative game, read under
 * {@link Server#runUnderServerLock(Runnable)} (the omniscient spectator feed), and a seated player's own client copy,
 * read on the Swing event thread that applies the server's packets to it (that player's filtered feed, see
 * {@link Seat}).</p>
 *
 * <p>Phase and turn changes are the exception: they are snapshotted immediately, on the thread that fires them (the
 * thread that is changing the game, so the read is consistent with its own writes). Bots can finish a whole phase in
 * well under the debounce window, and spectators should still see every phase and every turn.</p>
 *
 * <p>Ordering: every snapshot is stamped as soon as it has read the game, and all publishing goes through the one
 * executor in FIFO order. A debounced snapshot that waited for the server lock queues behind the immediate snapshots
 * the game thread queued meanwhile, and anything stamped before the last published snapshot is dropped, so {@code seq}
 * order is game order.</p>
 *
 * <p>The server replaces its game object wholesale when a save is loaded ({@code TWGameManager.setGame}); a periodic
 * check re-attaches the listener to the new game.</p>
 */
public final class GameBridge implements AutoCloseable {
    private static final MMLogger LOGGER = MMLogger.create(GameBridge.class);

    static final long DEBOUNCE_MILLIS = 100;
    static final long WATCH_MILLIS = 2000;

    private final GameSource source;
    private final Feed feed;
    private final ScheduledExecutorService executor;
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicLong seq = new AtomicLong();
    /** Taken right after each snapshot reads the game: the order snapshots must be published in. */
    private final AtomicLong buildStamp = new AtomicLong();
    private final AtomicLong eventCount = new AtomicLong();
    /** Set when a map may have changed; the next snapshot then rebuilds the board frame. */
    private final AtomicBoolean boardsDirty = new AtomicBoolean(true);
    private final Listener listener = new Listener();

    // Only touched on the executor thread.
    private Game attachedGame;
    private ViewModel.State lastPublished;
    private long lastPublishedStamp;
    private ViewModel.Boards lastBoards;
    private long boardRevision;

    /** The omniscient spectator bridge: the server's authoritative game into the gateway's spectator feed. */
    public GameBridge(Server server, GatewayServer gateway) {
        this(serverSource(server), gateway.spectatorFeed());
        gateway.setGameAttachedSupplier(() -> attachedGame != null);
    }

    GameBridge(GameSource source, Feed feed) {
        this.source = source;
        this.feed = feed;
        this.executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "Gateway snapshot (" + source.name() + ")");
            thread.setDaemon(true);
            return thread;
        });
    }

    static GameSource serverSource(Server server) {
        return new GameSource() {
            @Override
            public Game currentGame() {
                return (server.getGame() instanceof Game game) ? game : null;
            }

            @Override
            public void runLocked(Runnable action) {
                server.runUnderServerLock(action);
            }

            @Override
            public String name() {
                return "spectators";
            }
        };
    }

    public GameBridge start() {
        executor.scheduleWithFixedDelay(this::watch, 0, WATCH_MILLIS, TimeUnit.MILLISECONDS);
        return this;
    }

    boolean isAttached() {
        return attachedGame != null;
    }

    /** Requests a snapshot soon; many requests within the debounce window produce one snapshot. */
    public void requestSnapshot() {
        if (pending.compareAndSet(false, true)) {
            executor.schedule(this::snapshot, DEBOUNCE_MILLIS, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Re-attaches to the server's current game right away instead of on the next watch tick. Call this after replacing
     * the server's game (e.g. loading a scenario) and before anything starts playing it, or the first moves can be
     * missed. SPIKE-TODO: games replaced by a Java client (load savegame) still rely on the 2 s watch tick; a hook in
     * TWGameManager.setGame would remove that gap.
     */
    public void syncNow() throws Exception {
        executor.submit(this::watch).get(10, TimeUnit.SECONDS);
    }

    public long eventCount() {
        return eventCount.get();
    }

    public long publishedCount() {
        return seq.get();
    }

    /** Re-attaches to a replaced game object and publishes anything not yet seen (e.g. reports, which fire no event). */
    private void watch() {
        try {
            Game current = source.currentGame();
            if (current != attachedGame) {
                if (attachedGame != null) {
                    attachedGame.removeGameListener(listener);
                }
                attachedGame = current;
                if (attachedGame != null) {
                    attachedGame.addGameListener(listener);
                    LOGGER.info("Gateway ({}) attached to game {}", source.name(), attachedGame.getUUIDString());
                }
            }
            // Safety net for map changes that fire no event; rebuilding the hexes every couple of seconds is cheap.
            boardsDirty.set(true);
            requestSnapshot();
        } catch (RuntimeException e) {
            LOGGER.error(e, "Gateway game watch failed");
        }
    }

    /** A snapshot read under the server lock: the state, the boards when they had to be rebuilt, the read stamp. */
    private record Snapshot(ViewModel.State state, ViewModel.Boards boards, long stamp) {}

    /** Must run while the game cannot change (under the server lock, or on the thread changing the game). */
    private Snapshot read(Game game) {
        boolean rebuildBoards = boardsDirty.getAndSet(false);
        try {
            String gameId = source.gameId(game);
            ViewModel.Boards boards = rebuildBoards ? ViewModelBuilder.buildBoards(game, 0, gameId) : null;
            ViewModel.State state = ViewModelBuilder.build(game, 0, 0, gameId, source.isServerGame());
            return new Snapshot(state, boards, buildStamp.incrementAndGet());
        } catch (RuntimeException e) {
            if (rebuildBoards) {
                boardsDirty.set(true);
            }
            throw e;
        }
    }

    private void snapshot() {
        pending.set(false);
        Game game = attachedGame;
        if (game == null) {
            return;
        }
        Snapshot[] built = new Snapshot[1];
        try {
            source.runLocked(() -> built[0] = read(game));
        } catch (RuntimeException e) {
            // A failed snapshot must never disturb the game; the next event or watch tick retries.
            LOGGER.error(e, "Gateway snapshot failed");
            feed.broadcast(Frames.error("snapshot-failed", String.valueOf(e)));
            return;
        }
        // Not published inline: while this task waited for the server lock, the game thread may have queued
        // immediate phase/turn snapshots of older states on this executor. Queueing behind them keeps game order.
        executor.execute(() -> publishIfChanged(built[0]));
    }

    /** Runs on the game thread: build now, publish on the executor (FIFO, so frames stay in order). */
    private void snapshotNow(Game game) {
        Snapshot snapshot;
        try {
            snapshot = read(game);
        } catch (RuntimeException e) {
            LOGGER.error(e, "Gateway immediate snapshot failed; falling back to a debounced one");
            requestSnapshot();
            return;
        }
        executor.execute(() -> publishIfChanged(snapshot));
    }

    /**
     * Only on the executor thread. The stamp orders snapshots by when the game was read; one read before the last
     * published snapshot is stale and dropped, so spectators never see the game step backwards. A board frame is
     * published (with a new revision) before the first state that refers to it.
     */
    private void publishIfChanged(Snapshot snapshot) {
        if (snapshot.stamp() < lastPublishedStamp) {
            LOGGER.debug("Dropping stale snapshot (read #{}, last published #{})", snapshot.stamp(),
                  lastPublishedStamp);
            if (snapshot.boards() != null) {
                // Its board rebuild must not be lost with it.
                boardsDirty.set(true);
                requestSnapshot();
            }
            return;
        }
        lastPublishedStamp = snapshot.stamp();
        ViewModel.Boards boards = snapshot.boards();
        if ((boards != null) && ((lastBoards == null) || !lastBoards.gameId().equals(boards.gameId())
              || !lastBoards.boards().equals(boards.boards()))) {
            lastBoards = boards;
            boardRevision++;
            feed.publishBoards(Frames.toJson(withRevision(boards, boardRevision)));
            LOGGER.debug("Published board revision {} ({} boards)", boardRevision, boards.boards().size());
        }
        ViewModel.State built = withSeq(snapshot.state(), 0, boardRevision);
        if (built.equals(lastPublished)) {
            return;
        }
        lastPublished = built;
        ViewModel.State state = withSeq(built, seq.incrementAndGet(), boardRevision);
        feed.publishSnapshot(Frames.toJson(state));
        LOGGER.debug("Published snapshot {} ({} / {})", state.seq(), state.phase(), state.round());
    }

    private static ViewModel.Boards withRevision(ViewModel.Boards b, long revision) {
        return new ViewModel.Boards(b.type(), b.schemaVersion(), b.gameId(), revision, b.boards());
    }

    static ViewModel.State withSeq(ViewModel.State s, long seq, long boardRevision) {
        return new ViewModel.State(s.type(), s.schemaVersion(), seq, s.gameId(), s.phase(), s.round(),
              s.activePlayerId(), s.activePlayer(), boardRevision, s.boards(), s.players(), s.units(), s.attacks(),
              s.victory(), s.log(), s.turns(), s.turnIndex(), s.initiative(), s.events(), s.minefields(), s.hits(),
              s.heatRisks());
    }

    @Override
    public void close() {
        executor.shutdownNow();
        Game game = attachedGame;
        if (game != null) {
            game.removeGameListener(listener);
        }
    }

    /** Runs on the thread changing the game (usually the packet pump): it never sends, and builds only on steps. */
    private final class Listener extends GameListenerAdapter {
        private void changed(GameEvent event) {
            eventCount.incrementAndGet();
            requestSnapshot();
        }

        private void stepped(GameEvent event) {
            eventCount.incrementAndGet();
            if (event.getSource() instanceof Game game) {
                snapshotNow(game);
            } else {
                requestSnapshot();
            }
        }

        @Override
        public void gamePhaseChange(GamePhaseChangeEvent e) {
            stepped(e);
        }

        @Override
        public void gameTurnChange(GameTurnChangeEvent e) {
            stepped(e);
        }

        @Override
        public void gameEntityNew(GameEntityNewEvent e) {
            changed(e);
        }

        @Override
        public void gameEntityChange(GameEntityChangeEvent e) {
            changed(e);
        }

        @Override
        public void gameEntityRemove(GameEntityRemoveEvent e) {
            changed(e);
        }

        @Override
        public void gameBoardNew(GameBoardNewEvent e) {
            boardsDirty.set(true);
            changed(e);
        }

        @Override
        public void gameBoardChanged(GameBoardChangeEvent e) {
            boardsDirty.set(true);
            changed(e);
        }

        @Override
        public void gamePlayerChange(GamePlayerChangeEvent e) {
            changed(e);
        }
    }
}
