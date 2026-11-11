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
import megamek.common.CriticalSlot;
import megamek.common.Report;
import megamek.common.Team;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.equipment.IArmorState;
import megamek.common.equipment.Minefield;
import megamek.common.enums.GamePhase;
import megamek.common.game.Game;
import megamek.common.game.GameTurn;
import megamek.common.game.InitiativeRoll;
import megamek.common.options.OptionsConstants;
import megamek.common.rules.HeatShutdownTargets;
import megamek.common.turns.SpecificEntityTurn;
import megamek.common.units.Crew;
import megamek.common.equipment.WeaponMounted;
import megamek.common.units.Entity;
import megamek.common.units.Mek;
import megamek.common.units.Tank;
import megamek.common.units.Terrains;
import megamek.common.units.Terrain;
import megamek.common.units.UnitType;
import megamek.gateway.ViewModel.AttackView;
import megamek.gateway.ViewModel.BoardSummary;
import megamek.gateway.ViewModel.BoardView;
import megamek.gateway.ViewModel.CritView;
import megamek.gateway.ViewModel.EventView;
import megamek.gateway.ViewModel.Boards;
import megamek.gateway.ViewModel.HeatRiskView;
import megamek.gateway.ViewModel.HexView;
import megamek.gateway.ViewModel.InitiativeView;
import megamek.gateway.ViewModel.LocationView;
import megamek.gateway.ViewModel.LogEntry;
import megamek.gateway.ViewModel.MinefieldView;
import megamek.gateway.ViewModel.Movement;
import megamek.gateway.ViewModel.Pilot;
import megamek.gateway.ViewModel.PlayerView;
import megamek.gateway.ViewModel.Position;
import megamek.gateway.ViewModel.State;
import megamek.gateway.ViewModel.TurnView;
import megamek.gateway.ViewModel.UnitView;
import megamek.gateway.ViewModel.VictoryView;

/**
 * Builds the {@link ViewModel.State} and {@link ViewModel.Boards} frames from a {@link Game}: the server's
 * authoritative game for spectators, or a seated player's own client-side copy (which the server has already filtered
 * for that player) for player views. Read-only: it never changes the game. It is not thread-safe with respect to the
 * game; callers must hold whatever lock guards the game (see {@link GameBridge}).
 */
public final class ViewModelBuilder {

    public static final int SCHEMA_VERSION = 2;

    /** Most recent game log lines kept in a snapshot. */
    static final int MAX_LOG_LINES = 150;

    private static final Pattern LINE_BREAK_TAGS = Pattern.compile("(?i)<br\\s*/?>|</div>|</p>|</tr>");
    private static final Pattern TAGS = Pattern.compile("<[^>]*>");
    private static final Pattern SPACES = Pattern.compile("[ \\t\\u00A0]+");

    private ViewModelBuilder() {}

    public static State build(Game game, long seq) {
        return build(game, seq, 0);
    }

    public static State build(Game game, long seq, long boardRevision) {
        return build(game, seq, boardRevision, game.getUUIDString());
    }

    /**
     * @param gameId the id to report; a seated player's client-side game has its own id, so seats report the server's
     */
    public static State build(Game game, long seq, long boardRevision, String gameId) {
        return build(game, seq, boardRevision, gameId, true);
    }

    /**
     * @param serverGame true for the server's own game; false for a client-side copy, whose reports carry no subject
     *                   ({@code Report.subject} is transient)
     */
    public static State build(Game game, long seq, long boardRevision, String gameId, boolean serverGame) {
        List<RoundReports> rounds = reports(game, serverGame);
        AttackExtractor.Extracted fire = fire(game, rounds);
        return new State("state",
              SCHEMA_VERSION,
              seq,
              gameId,
              game.getPhase().name().toLowerCase(Locale.ROOT),
              game.getCurrentRound(),
              activePlayerId(game),
              activePlayerName(game),
              boardRevision,
              boardSummaries(game),
              players(game),
              units(game),
              fire.attacks(),
              victory(game),
              log(rounds),
              turns(game),
              (game.getTurnIndex() >= 0) ? game.getTurnIndex() : null,
              initiative(game),
              events(game, rounds),
              minefields(game),
              fire.hits().isEmpty() ? null : fire.hits(),
              heatRisks(game));
    }

    /** The current round's attacks and (additive 0.10) their hits, read once from its reports. */
    static AttackExtractor.Extracted fire(Game game, List<RoundReports> rounds) {
        int round = Math.max(1, game.getCurrentRound());
        for (RoundReports reports : rounds) {
            if (reports.round() == round) {
                return AttackExtractor.extractAll(round, reports.lines());
            }
        }
        return new AttackExtractor.Extracted(List.of(), List.of());
    }

    /**
     * The heat at which the engine's HeatResolver rolls for an ammunition explosion ({@code entity.heat >= 19} in
     * its end-phase heat effects; the engine has no named constant for it). Mirrored here as the heat-risk view's
     * {@code ammoRiskHeat}; the shutdown numbers come from {@link HeatShutdownTargets} itself.
     */
    static final int AMMO_RISK_HEAT = 19;

    /**
     * Additive 0.10: the units at or over the engine's first shutdown heat ({@link HeatShutdownTargets#FIRST_SHUTDOWN_HEAT}),
     * with the engine's Avoid number for that heat and its automatic-shutdown heat (30, or 50 on the TacOps scale, as
     * HeatResolver sets it). Null when no unit is at risk, so frames stay as they were.
     */
    static @Nullable List<HeatRiskView> heatRisks(Game game) {
        boolean tacOps = game.getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_HEAT);
        List<HeatRiskView> risks = new ArrayList<>();
        for (Entity entity : game.getEntitiesVector()) {
            if (heatCapacity(entity) == null) {
                continue;
            }
            HeatRiskView risk = heatRisk(entity.getId(), entity.heat, entity.isShutDown(), tacOps);
            if (risk != null) {
                risks.add(risk);
            }
        }
        risks.sort(Comparator.comparingInt(HeatRiskView::unitId));
        return risks.isEmpty() ? null : risks;
    }

    /** One unit's heat risk from its heat, by the engine's thresholds; null below the first shutdown heat. */
    static @Nullable HeatRiskView heatRisk(int unitId, int heat, boolean shutdown, boolean tacOpsHeat) {
        int first = HeatShutdownTargets.FIRST_SHUTDOWN_HEAT;
        int auto = tacOpsHeat ? 50 : 30;
        if (heat < first) {
            return null;
        }
        String level = (heat >= auto) ? "auto" : (heat >= AMMO_RISK_HEAT) ? "ammo" : "shutdown";
        Integer avoid = (heat >= auto) ? null : HeatShutdownTargets.avoidNumber(heat);
        return new HeatRiskView(unitId, heat, level, avoid, first, AMMO_RISK_HEAT, auto, shutdown);
    }

    /** Minefield types by the engine's index ({@code Minefield.TYPE_*}), as the wire spells them (0.9). */
    static final List<String> MINE_TYPES = List.of("conventional", "command-detonated", "vibrabomb", "active", "emp",
          "inferno", "tripwire", "pitfall");

    static String mineType(int type) {
        return ((type >= 0) && (type < MINE_TYPES.size())) ? MINE_TYPES.get(type) : "unknown";
    }

    /**
     * The minefields in this game (0.9), by hex then type: all of them in the server's game, and in a seat's copy the
     * ones the server told that player about. Null when there are none, so frames without mines stay as they were.
     */
    static @Nullable List<MinefieldView> minefields(Game game) {
        List<MinefieldView> views = new ArrayList<>();
        for (Coords c : java.util.Collections.list(game.getMinedCoords())) {
            for (Minefield mf : game.getMinefields(c)) {
                boolean weighted = (mf.getType() == Minefield.TYPE_VIBRABOMB) || (mf.getType() == Minefield.TYPE_EMP);
                views.add(new MinefieldView(new Position(c.getX(), c.getY()), mineType(mf.getType()), mf.getDensity(),
                      mf.getPlayerId(), weighted ? mf.getSetting() : null));
            }
        }
        if (views.isEmpty()) {
            return null;
        }
        views.sort(Comparator.comparingInt((MinefieldView v) -> v.pos().y()).thenComparingInt(v -> v.pos().x())
              .thenComparingInt(v -> MINE_TYPES.indexOf(v.type())));
        return views;
    }

    /** The current round's critical events, read from its reports. */
    static List<EventView> events(Game game, List<RoundReports> rounds) {
        int round = Math.max(1, game.getCurrentRound());
        for (RoundReports reports : rounds) {
            if (reports.round() == round) {
                return EventExtractor.extract(round, reports.lines());
            }
        }
        return List.of();
    }

    /** The engine's turn list of the current phase, as the server sent it to every client. */
    static List<TurnView> turns(Game game) {
        List<TurnView> turns = new ArrayList<>();
        for (GameTurn turn : game.getTurnsList()) {
            turns.add(new TurnView(turn.playerId(),
                  (turn instanceof SpecificEntityTurn specific) ? specific.getEntityNum() : null));
        }
        return turns;
    }

    /**
     * The initiative rolls of this round, highest first (rank 1 won): each team's, or each unit's under individual
     * initiative (the engine then rolls per entity). Observer teams and anything without a roll (lobby, before the
     * first initiative) are left out. Ties that the rolls do not break share a rank.
     */
    static List<InitiativeView> initiative(Game game) {
        List<InitiativeView> views = new ArrayList<>();
        if (game.getOptions().booleanOption(OptionsConstants.RPG_INDIVIDUAL_INITIATIVE)) {
            for (Entity entity : game.getEntitiesVector()) {
                Player owner = entity.getOwner();
                if (rolled(entity.getInitiative()) && (owner != null) && !owner.isObserver()) {
                    views.add(initiativeView(owner.getTeam(), List.of(owner.getId()), entity.getId(),
                          entity.getInitiative()));
                }
            }
        } else {
            for (Team team : game.getTeams()) {
                if (!team.isObserverTeam() && rolled(team.getInitiative())) {
                    views.add(initiativeView(team.getId(),
                          team.nonObserverPlayers().stream().map(Player::getId).sorted().toList(), null,
                          team.getInitiative()));
                }
            }
        }
        // Highest first; equal rolls (after tie-breaks) share a rank. InitiativeView keeps the roll only as numbers,
        // so compare them roll by roll, as InitiativeRoll.compareTo does.
        views.sort((a, b) -> compareRolls(b.rolls(), a.rolls()));
        List<InitiativeView> ranked = new ArrayList<>();
        int rank = 0;
        for (int i = 0; i < views.size(); i++) {
            InitiativeView v = views.get(i);
            if ((i == 0) || (compareRolls(v.rolls(), views.get(i - 1).rolls()) != 0)) {
                rank = i + 1;
            }
            ranked.add(new InitiativeView(v.teamId(), v.playerIds(), v.unitId(), v.rolls(), v.text(), rank));
        }
        return ranked;
    }

    private static boolean rolled(@Nullable InitiativeRoll roll) {
        return (roll != null) && (roll.size() > 0) && (roll.getRoll(0) >= 0);
    }

    private static InitiativeView initiativeView(int teamId, List<Integer> playerIds, @Nullable Integer unitId,
          InitiativeRoll roll) {
        List<Integer> rolls = new ArrayList<>();
        for (int r = 0; r < roll.size(); r++) {
            rolls.add(roll.getRoll(r));
        }
        return new InitiativeView(teamId, playerIds, unitId, rolls, roll.toString(), 0);
    }

    private static int compareRolls(List<Integer> a, List<Integer> b) {
        for (int i = 0; i < Math.min(a.size(), b.size()); i++) {
            int c = Integer.compare(a.get(i), b.get(i));
            if (c != 0) {
                return c;
            }
        }
        return 0;
    }

    public static String buildJson(Game game, long seq) {
        return Frames.toJson(build(game, seq));
    }

    /** The {@code board} frame: all boards of the game with their hexes, ordered by board id. */
    public static Boards buildBoards(Game game, long revision) {
        return buildBoards(game, revision, game.getUUIDString());
    }

    public static Boards buildBoards(Game game, long revision, String gameId) {
        List<BoardView> boards = new ArrayList<>();
        for (Board board : sortedBoards(game)) {
            boards.add(board(board));
        }
        return new Boards("board", SCHEMA_VERSION, gameId, revision, boards);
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
                  player.getColour().name().toLowerCase(Locale.ROOT), player.isBot(), player.isObserver(),
                  player.isGhost(), player.isDone()));
        }
        players.sort(Comparator.comparingInt(PlayerView::id));
        return players;
    }

    static List<Board> sortedBoards(Game game) {
        List<Board> boards = new ArrayList<>(game.getBoards().values());
        boards.removeIf(b -> (b == null) || (b.getWidth() <= 0) || (b.getHeight() <= 0));
        boards.sort(Comparator.comparingInt(Board::getBoardId));
        return boards;
    }

    static List<BoardSummary> boardSummaries(Game game) {
        List<BoardSummary> summaries = new ArrayList<>();
        for (Board board : sortedBoards(game)) {
            summaries.add(new BoardSummary(board.getBoardId(), board.getBoardName(), board.getWidth(),
                  board.getHeight()));
        }
        return summaries;
    }

    static BoardView board(Board board) {
        List<HexView> hexes = new ArrayList<>(board.getWidth() * board.getHeight());
        for (int y = 0; y < board.getHeight(); y++) {
            for (int x = 0; x < board.getWidth(); x++) {
                Hex hex = board.getHex(x, y);
                if (hex != null) {
                    hexes.add(hex(x, y, hex));
                }
            }
        }
        return new BoardView(board.getBoardId(), board.getBoardName(), board.getWidth(), board.getHeight(), hexes);
    }

    static HexView hex(int x, int y, Hex hex) {
        List<String> terrain = new ArrayList<>();
        for (int type : hex.getTerrainTypes()) {
            String entry = Terrains.getName(type) + ":" + hex.terrainLevel(type);
            Terrain t = hex.getTerrain(type);
            if ((t != null) && (t.getExits() != 0)) {
                entry += "@" + t.getExits();
            }
            terrain.add(entry);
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
              pilot(entity.getCrew()),
              UnitArt.iconFor(entity),
              locations(entity),
              heatCapacity(entity),
              entity.heatBuildup,
              crits(entity),
              entity.isHullDown());
    }

    private static final String[] MEK_SYSTEMS = { "life-support", "sensors", "cockpit", "engine", "gyro" };

    /**
     * Lasting critical damage, from the unit's critical slots (hits taken this phase included) and status: a 'Mek's
     * system hits and damaged actuators, destroyed and jammed weapons, a vehicle's motive, turret and crew damage.
     * Equipment in a location that is gone is left out (the location shows as destroyed).
     */
    static List<CritView> crits(Entity entity) {
        List<CritView> crits = new ArrayList<>();
        if (entity instanceof Mek mek) {
            for (int system = Mek.SYSTEM_LIFE_SUPPORT; system <= Mek.SYSTEM_GYRO; system++) {
                int hits = 0;
                for (int loc = 0; loc < mek.locations(); loc++) {
                    hits += mek.getHitCriticalSlots(CriticalSlot.TYPE_SYSTEM, system, loc);
                }
                if (hits > 0) {
                    crits.add(new CritView(MEK_SYSTEMS[system], null, mek.getSystemName(system), hits));
                }
            }
            for (int loc = 0; loc < mek.locations(); loc++) {
                for (int i = 0; i < mek.getNumberOfCriticalSlots(loc); i++) {
                    CriticalSlot slot = mek.getCritical(loc, i);
                    if ((slot != null) && (slot.getType() == CriticalSlot.TYPE_SYSTEM)
                          && (slot.getIndex() >= Mek.ACTUATOR_SHOULDER) && (slot.getIndex() <= Mek.ACTUATOR_FOOT)
                          && slot.isDamaged() && !slot.isMissing()) {
                        crits.add(new CritView("actuator", mek.getLocationAbbr(loc),
                              mek.getSystemName(slot.getIndex()), 1));
                    }
                }
            }
        }
        for (WeaponMounted weapon : entity.getWeaponList()) {
            if (weapon.isMissing()) {
                continue;
            }
            String location = entity.getLocationAbbr(weapon.getLocation());
            if (weapon.isHit() || weapon.isDestroyed() || weapon.isBreached()) {
                crits.add(new CritView("weapon", location, weapon.getDesc(), 1));
            } else if (weapon.isJammed()) {
                crits.add(new CritView("jammed", location, weapon.getDesc(), 1));
            }
        }
        if (entity instanceof Tank tank) {
            if (tank.getMotiveDamage() > 0) {
                crits.add(new CritView("motive", null, "Motive system", tank.getMotiveDamage()));
            }
            if (tank.isImmobile(false)) {
                crits.add(new CritView("immobile", null, "Immobile", 1));
            }
            if ((tank.getLocTurret() >= 0) && (tank.getLocTurret() < tank.locations())
                  && tank.isTurretLocked(tank.getLocTurret())) {
                crits.add(new CritView("turret", tank.getLocationAbbr(tank.getLocTurret()), "Turret locked", 1));
            }
            if (tank.getSensorHits() > 0) {
                crits.add(new CritView("sensors", null, "Sensors", tank.getSensorHits()));
            }
            if (tank.isEngineHit()) {
                crits.add(new CritView("engine", null, "Engine", 1));
            }
            if (tank.isDriverHit()) {
                crits.add(new CritView("crew", null, "Driver hit", 1));
            }
            if (tank.isCommanderHit()) {
                crits.add(new CritView("crew", null, "Commander hit", 1));
            }
            if (tank.getStunnedTurns() > 0) {
                crits.add(new CritView("crew", null, "Crew stunned", tank.getStunnedTurns()));
            }
        }
        return crits;
    }

    /** The heat the unit sinks each turn, as the end phase dissipates it; null for units that do not track heat. */
    static @Nullable Integer heatCapacity(Entity entity) {
        if (!entity.tracksHeat()) {
            return null;
        }
        int capacity = entity.getHeatCapacityWithWater();
        return (capacity == Entity.DOES_NOT_TRACK_HEAT) ? null : capacity;
    }

    /**
     * Every location that has armor or internal structure, in the engine's location order. Locations with neither
     * (a vehicle's body, unused slots) are left out; the engine's negative armor states (not applicable, doomed,
     * destroyed) read as 0, and doomed, destroyed or blown-off locations are marked {@code destroyed}.
     */
    static List<LocationView> locations(Entity entity) {
        List<LocationView> locations = new ArrayList<>();
        for (int loc = 0; loc < entity.locations(); loc++) {
            int armorMax = Math.max(0, entity.getOArmor(loc, false));
            int internalMax = Math.max(0, entity.getOInternal(loc));
            if ((armorMax == 0) && (internalMax == 0)) {
                continue;
            }
            int internal = entity.getInternal(loc);
            boolean destroyed = entity.isLocationBlownOff(loc) || (internal == IArmorState.ARMOR_DOOMED)
                  || (internal == IArmorState.ARMOR_DESTROYED);
            boolean rear = entity.hasRearArmor(loc);
            locations.add(new LocationView(entity.getLocationAbbr(loc), entity.getLocationName(loc),
                  destroyed ? 0 : Math.max(0, entity.getArmor(loc, false)), armorMax,
                  rear ? (destroyed ? 0 : Math.max(0, entity.getArmor(loc, true))) : null,
                  rear ? Math.max(0, entity.getOArmor(loc, true)) : null,
                  destroyed ? 0 : Math.max(0, internal), internalMax, destroyed));
        }
        return locations;
    }

    static @Nullable Pilot pilot(@Nullable Crew crew) {
        if (crew == null) {
            return null;
        }
        return new Pilot(crew.getName(), crew.getGunnery(), crew.getPiloting(), crew.getHits(),
              crew.isUnconscious(), crew.isDead());
    }

    /** The rendered reports of one round (rendered once per snapshot; Report.text() is stateful). */
    record RoundReports(int round, List<AttackExtractor.Line> lines) {}

    /**
     * The previous and the current round's reports: the log shows both so a new viewer sees context, attacks are read
     * from the current round only.
     */
    static List<RoundReports> reports(Game game, boolean serverGame) {
        List<RoundReports> rounds = new ArrayList<>();
        int round = game.getCurrentRound();
        // GameReports files round 0 (initial deployment) under round 1, so start at 1 to avoid listing it twice.
        for (int r = Math.max(1, round - 1); r <= Math.max(1, round); r++) {
            List<Report> reports = game.getReports(r);
            if (reports == null) {
                continue;
            }
            List<AttackExtractor.Line> lines = new ArrayList<>(reports.size());
            for (Report report : reports) {
                lines.add(new AttackExtractor.Line(report.messageId, serverGame ? report.subject : -1,
                      report.text()));
            }
            rounds.add(new RoundReports(r, lines));
        }
        return rounds;
    }

    /** The attacks of the current round, read from its reports. */
    static List<AttackView> attacks(Game game, List<RoundReports> rounds) {
        int round = Math.max(1, game.getCurrentRound());
        for (RoundReports reports : rounds) {
            if (reports.round() == round) {
                return AttackExtractor.extract(round, reports.lines());
            }
        }
        return List.of();
    }

    /** Who won, in the victory phase only (the engine sets the winner before it enters that phase). */
    static @Nullable VictoryView victory(Game game) {
        if (game.getPhase() != GamePhase.VICTORY) {
            return null;
        }
        int playerId = game.getVictoryPlayerId();
        int teamId = game.getVictoryTeam();
        List<String> winners = new ArrayList<>();
        if (playerId != Player.PLAYER_NONE) {
            Player player = game.getPlayer(playerId);
            if (player != null) {
                winners.add(player.getName());
            }
        } else if (teamId != Player.TEAM_NONE) {
            for (Player player : game.getPlayersList()) {
                if (player.getTeam() == teamId) {
                    winners.add(player.getName());
                }
            }
            winners.sort(null);
        }
        boolean draw = (playerId == Player.PLAYER_NONE) && (teamId == Player.TEAM_NONE);
        return new VictoryView(draw, (playerId == Player.PLAYER_NONE) ? null : playerId,
              (teamId == Player.TEAM_NONE) ? null : teamId, winners);
    }

    /** The log tail: report HTML flattened to plain text lines, at most {@link #MAX_LOG_LINES}. */
    static List<LogEntry> log(List<RoundReports> rounds) {
        List<LogEntry> lines = new ArrayList<>();
        for (RoundReports reports : rounds) {
            StringBuilder text = new StringBuilder();
            for (AttackExtractor.Line line : reports.lines()) {
                text.append(line.html());
            }
            for (String line : plainTextLines(text.toString())) {
                lines.add(new LogEntry(reports.round(), line));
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
