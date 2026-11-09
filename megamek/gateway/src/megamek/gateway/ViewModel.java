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

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The JSON view model sent to spectators and players. These records are the wire contract: field names and nesting map
 * one to one onto the JSON (Jackson serializes record components in declaration order). Coordinates are MegaMek's
 * native 0-based board coordinates (the Java client displays them 1-based, e.g. x=3,y=11 is hex "0412").
 *
 * <p>Protocol 0.2 splits the map out of {@code state}: the hexes of every board travel in a separate {@link Boards}
 * frame, sent on connect and whenever a map changes, and {@code state} names the {@code boardRevision} it belongs
 * to.</p>
 */
public final class ViewModel {

    private ViewModel() {}

    /**
     * 0.8: {@code turns} is the engine's turn list for the current phase, in order (turns already played stay in it),
     * and {@code turnIndex} the turn being played (absent before the first); in report phases the list is the last
     * turn phase's. {@code initiative}: each team's roll this round, ranked. {@code events}: the current round's
     * critical events. {@code minefields} (0.9): the minefields this view knows of (absent when none).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(String type, int schemaVersion, long seq, String gameId, String phase, int round,
          Integer activePlayerId, String activePlayer, long boardRevision, List<BoardSummary> boards,
          List<PlayerView> players, List<UnitView> units, List<AttackView> attacks, VictoryView victory,
          List<LogEntry> log, List<TurnView> turns, Integer turnIndex, List<InitiativeView> initiative,
          List<EventView> events, List<MinefieldView> minefields) {}

    /**
     * A minefield (0.9), as this view knows it. The engine decides who knows what: a seat sees the minefields the
     * server told its player about (its own and its team's, and enemy ones once revealed — by a detonation, a probe,
     * being seen laid); the spectator feed, like the rest of it, sees all. {@code type} is {@code conventional},
     * {@code command-detonated}, {@code vibrabomb}, {@code active}, {@code emp}, {@code inferno}, {@code tripwire} or
     * {@code pitfall}; {@code density} the damage it does; {@code ownerId} the player who laid it; {@code setting} a
     * vibrabomb's or EMP mine's weight setting in tons (null for other types).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MinefieldView(Position pos, String type, int density, int ownerId, Integer setting) {}

    /**
     * One turn of the phase (0.8): whose it is and, for a turn that belongs to one unit (individual initiative, a
     * counter-grapple, ...), that unit; null when the player picks which of their units acts.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TurnView(int playerId, Integer unitId) {}

    /**
     * An initiative roll this round (0.8): a team's, or with individual initiative (the Solaris VII bouts) one unit's
     * ({@code unitId}, null for a team roll). {@code rolls} are dice plus bonus (a tie adds rolls), {@code text} the
     * engine's own rendering ("8[6+2] / 11[9+2]"), {@code rank} 1 for the winner. The highest roll wins; turns go to
     * the lowest first, so the loser moves first.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record InitiativeView(int teamId, List<Integer> playerIds, Integer unitId, List<Integer> rolls, String text,
          int rank) {}

    /** The {@code board} frame: every board of the game, with all hexes. */
    public record Boards(String type, int schemaVersion, String gameId, long revision, List<BoardView> boards) {}

    public record BoardSummary(int id, String name, int width, int height) {}

    /**
     * {@code ghost}: nobody is connected for this player, so the seat can be taken (by a Java client or a browser).
     * {@code done}: the player has finished the current phase (MegaMek's "Done" / ready flag).
     */
    public record PlayerView(int id, String name, int team, String colour, boolean bot, boolean observer,
          boolean ghost, boolean done) {}

    public record BoardView(int id, String name, int width, int height, List<HexView> hexes) {}

    /**
     * {@code terrain} entries are {@code "<terrain name>:<level>"}, using MegaMek's internal terrain names, followed by
     * {@code "@<exits>"} when the terrain has exits (a bit mask, bit d set = connects towards direction d, 0 = north,
     * clockwise), e.g. {@code "road:1@9"} for a road running north to south.
     */
    public record HexView(int x, int y, int elevation, List<String> terrain) {}

    /**
     * {@code icon}: the URL path of the unit's MegaMek icon on this gateway ({@code /art/units/...}, see
     * {@link UnitArt}), or null when unit art is off or there is no icon file for the unit (draw the glyph token).
     * {@code locations} (0.8): armor and internal structure per location, in the engine's location order.
     * {@code heatCapacity} (0.8): the heat the unit sinks per turn (null when it does not track heat);
     * {@code heatBuildup} (0.8): heat built up so far this round (movement, fire), added in the end phase.
     * {@code crits} (0.8): the unit's lasting critical damage, see {@link CritView}. {@code hullDown} (0.8).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record UnitView(int id, String name, String chassis, String model, String unitType, int ownerId,
          String owner, Position pos, int boardId, int facing, int secondaryFacing, int elevation, double tonnage,
          Movement move, int armorRemaining, int armorMax, int internalRemaining, int internalMax, int heat,
          boolean shutdown, boolean prone, boolean destroyed, boolean doomed, boolean deployed, boolean done,
          boolean removed, Pilot pilot, String icon, List<LocationView> locations, Integer heatCapacity,
          int heatBuildup, List<CritView> crits, boolean hullDown) {}

    /**
     * Lasting critical damage (0.8), read from the unit's critical slots and status: {@code kind} is one of
     * {@code engine}, {@code gyro}, {@code sensors}, {@code life-support}, {@code cockpit} (with {@code hits}),
     * {@code actuator} (a damaged actuator, by location), {@code weapon} (destroyed), {@code jammed}, and for vehicles
     * {@code motive}, {@code immobile}, {@code turret}, {@code crew}. {@code name} is the engine's name for the system or
     * equipment; {@code location} its location abbreviation, or null for a whole-unit effect.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CritView(String kind, String location, String name, int hits) {}

    /**
     * A critical event of the current round (0.8), read from the engine's reports (see {@link EventExtractor}):
     * {@code kind} is {@code crit}, {@code limb}, {@code section}, {@code ammo}, {@code shutdown}, {@code startup},
     * {@code pilot-hit}, {@code unconscious}, {@code conscious}, {@code pilot-killed}, {@code destroyed}, {@code crew},
     * {@code turret} or {@code motive}, and (0.9) {@code mine} (a unit hits a minefield), {@code mine-cleared},
     * {@code mine-accident} (set off while being cleared) or {@code mine-found}; {@code text} is the report line; {@code unitId} the unit it is about (null
     * when the report does not say).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record EventView(int round, int index, String kind, Integer unitId, String text) {}

    /**
     * One location's armor and internal structure, current and original, as the engine keeps them (0.8):
     * {@code abbr} is the engine's abbreviation ("LA", "CT", "FR", ...) and {@code name} its full name; {@code rear}
     * and {@code rearMax} are null when the location has no rear armor. A destroyed, doomed or blown-off location
     * reports {@code destroyed} and 0 remaining.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record LocationView(String abbr, String name, int armor, int armorMax, Integer rear, Integer rearMax,
          int internal, int internalMax, boolean destroyed) {}

    public record Position(int x, int y) {}

    public record Movement(int walk, int run, int jump) {}

    public record Pilot(String name, int gunnery, int piloting, int hits, boolean unconscious, boolean dead) {}

    /**
     * One resolved attack of the current round, read from the engine's own reports (see {@link AttackExtractor}).
     * {@code kind} is {@code "weapon"} or {@code "physical"}; {@code targetId} is null for hex/building targets;
     * {@code toHit}/{@code roll}/{@code hit} are null when the report does not say (e.g. obscured in double-blind).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AttackView(int round, int index, String kind, int attackerId, Integer targetId, String target,
          String weapon, Integer toHit, Integer roll, Boolean hit, int damage, List<String> locations) {}

    /** Present only in the victory phase. {@code playerId} for a solo winner, {@code teamId} for a team win. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record VictoryView(boolean draw, Integer playerId, Integer teamId, List<String> winners) {}

    public record LogEntry(int round, String text) {}
}
