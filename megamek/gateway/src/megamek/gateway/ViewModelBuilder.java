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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import jakarta.annotation.Nullable;
import megamek.common.Hex;
import megamek.common.Player;
import megamek.common.Report;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.game.Game;
import megamek.common.game.GameTurn;
import megamek.common.units.Crew;
import megamek.common.units.Entity;
import megamek.common.units.Terrains;
import megamek.common.units.UnitType;
import megamek.gateway.ViewModel.BoardView;
import megamek.gateway.ViewModel.HexView;
import megamek.gateway.ViewModel.LogEntry;
import megamek.gateway.ViewModel.Movement;
import megamek.gateway.ViewModel.Pilot;
import megamek.gateway.ViewModel.PlayerView;
import megamek.gateway.ViewModel.Position;
import megamek.gateway.ViewModel.State;
import megamek.gateway.ViewModel.UnitView;

/**
 * Builds the spectator {@link ViewModel.State} from the authoritative server {@link Game}. Read-only: it never
 * changes the game. It is not thread-safe with respect to the game; callers must hold whatever lock guards the game
 * (see {@link GameBridge}).
 *
 * <p>SPIKE: this is an omniscient spectator view. It ignores double-blind / hidden-unit visibility and report
 * obscuring, so it must not be offered to players of a hidden-information game as-is.</p>
 */
public final class ViewModelBuilder {

    public static final int SCHEMA_VERSION = 1;

    /** Most recent game log lines kept in a snapshot. */
    static final int MAX_LOG_LINES = 150;

    private static final Pattern LINE_BREAK_TAGS = Pattern.compile("(?i)<br\\s*/?>|</div>|</p>|</tr>");
    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\u00A0]+");

    private ViewModelBuilder() {}

    public static State build(Game game, long seq) {
        return new State("state",
              SCHEMA_VERSION,
              seq,
              game.getUUIDString(),
              game.getPhase().name().toLowerCase(Locale.ROOT),
              game.getCurrentRound(),
              activePlayerId(game),
              activePlayerName(game),
              players(game),
              board(game),
              units(game),
              log(game));
    }

    public static String buildJson(Game game, long seq) {
        return Frames.toJson(build(game, seq));
    }

    private static @Nullable Integer activePlayerId(Game game) {
        GameTurn turn = game.getTurn();
        return (turn == null) ? null : turn.playerId();
    }

    private static @Nullable String activePlayerName(Game game) {
        Integer id = activePlayerId(game);
        Player player = (id == null) ? null : game.getPlayer(id);
        return (player == null) ? null : player.getName();
    }

    static List<PlayerView> players(Game game) {
        List<PlayerView> players = new ArrayList<>();
        for (Player player : game.getPlayersList()) {
            players.add(new PlayerView(player.getId(), player.getName(), player.getTeam(),
                  player.getColour().name().toLowerCase(Locale.ROOT), player.isBot(), player.isObserver()));
        }
        players.sort(Comparator.comparingInt(PlayerView::id));
        return players;
    }

    /** SPIKE-TODO: only board 0 is serialized; multi-board games report boardCount but not the other maps. */
    static @Nullable BoardView board(Game game) {
        Board board = game.getBoard(0);
        if (board == null) {
            return null;
        }
        List<HexView> hexes = new ArrayList<>(board.getWidth() * board.getHeight());
        for (int y = 0; y < board.getHeight(); y++) {
            for (int x = 0; x < board.getWidth(); x++) {
                Hex hex = board.getHex(x, y);
                if (hex != null) {
                    hexes.add(hex(x, y, hex));
                }
            }
        }
        return new BoardView(board.getBoardId(), board.getBoardName(), board.getWidth(), board.getHeight(),
              game.getBoards().size(), hexes);
    }

    static HexView hex(int x, int y, Hex hex) {
        List<String> terrain = new ArrayList<>();
        for (int type : hex.getTerrainTypes()) {
            terrain.add(Terrains.getName(type) + ":" + hex.terrainLevel(type));
        }
        terrain.sort(null);
        return new HexView(x, y, hex.getLevel(), terrain);
    }

    /** Units on the board first, then units that have left the game (destroyed, fled, ...), each ordered by id. */
    static List<UnitView> units(Game game) {
        List<UnitView> units = new ArrayList<>();
        for (Entity entity : game.getEntitiesVector()) {
            units.add(unit(entity, false));
        }
        units.sort(Comparator.comparingInt(UnitView::id));
        List<UnitView> removed = new ArrayList<>();
        for (Entity entity : game.getOutOfGameEntitiesVector()) {
            removed.add(unit(entity, true));
        }
        removed.sort(Comparator.comparingInt(UnitView::id));
        units.addAll(removed);
        return units;
    }

    static UnitView unit(Entity entity, boolean removed) {
        Coords coords = entity.getPosition();
        Player owner = entity.getOwner();
        return new UnitView(entity.getId(),
              entity.getShortName(),
              entity.getChassis(),
              entity.getModel(),
              UnitType.getTypeName(entity.getUnitType()),
              entity.getOwnerId(),
              (owner == null) ? null : owner.getName(),
              (coords == null || removed) ? null : new Position(coords.getX(), coords.getY()),
              entity.getBoardId(),
              entity.getFacing(),
              entity.getSecondaryFacing(),
              entity.getElevation(),
              entity.getWeight(),
              new Movement(entity.getWalkMP(), entity.getRunMP(), entity.getJumpMP()),
              Math.max(0, entity.getTotalArmor()),
              Math.max(0, entity.getTotalOArmor()),
              Math.max(0, entity.getTotalInternal()),
              Math.max(0, entity.getTotalOInternal()),
              entity.getHeat(),
              entity.isShutDown(),
              entity.isProne(),
              entity.isDestroyed(),
              entity.isDoomed(),
              entity.isDeployed(),
              entity.isDone(),
              removed,
              pilot(entity.getCrew()));
    }

    static @Nullable Pilot pilot(@Nullable Crew crew) {
        if (crew == null) {
            return null;
        }
        return new Pilot(crew.getName(), crew.getGunnery(), crew.getPiloting(), crew.getHits(),
              crew.isUnconscious(), crew.isDead());
    }

    /**
     * The tail of the game log: the current round's reports, preceded by the previous round's so a new spectator
     * sees context. Report HTML is flattened to plain text lines.
     */
    static List<LogEntry> log(Game game) {
        List<LogEntry> lines = new ArrayList<>();
        int round = game.getCurrentRound();
        // GameReports files round 0 (initial deployment) under round 1, so start at 1 to avoid listing it twice.
        for (int r = Math.max(1, round - 1); r <= Math.max(1, round); r++) {
            List<Report> reports = game.getReports(r);
            if (reports == null) {
                continue;
            }
            StringBuilder text = new StringBuilder();
            for (Report report : reports) {
                text.append(report.text());
            }
            for (String line : plainTextLines(text.toString())) {
                lines.add(new LogEntry(r, line));
            }
        }
        return (lines.size() > MAX_LOG_LINES) ? List.copyOf(lines.subList(lines.size() - MAX_LOG_LINES, lines.size()))
              : lines;
    }

    static List<String> plainTextLines(String html) {
        String text = LINE_BREAK_TAGS.matcher(html).replaceAll("\n");
        text = TAGS.matcher(text).replaceAll("");
        text = text.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
              .replace("&#39;", "'").replace("&amp;", "&");
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            String trimmed = SPACES.matcher(line).replaceAll(" ").strip();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }
}
