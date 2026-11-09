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
import megamek.gateway.ViewModel.Position;

/**
 * The typed command contract between a seated browser and the gateway (protocol 0.4, physical attacks and
 * deployment options 0.5). Requests are deserialized
 * strictly into these records (unknown fields are an error); replies are serialized from them. Like
 * {@link ViewModel}, these records are the wire contract and the client's contract test parses this file.
 *
 * <p>Two kinds of request: <b>queries</b> ({@code moveOptions}, {@code planMove}, {@code planAttack},
 * {@code planPhysical}, {@code deployOptions}) ask the
 * engine's own client-side code (path finder, to-hit calculation) about the seat's game and get a reply; <b>commands</b>
 * ({@code done}, {@code move}, {@code fire}, {@code physical}, {@code deploy}) become the ordinary packets a Java
 * client sends, and the
 * server validates them exactly as it validates a Java client's. Every command is answered with an {@link Ack} saying
 * whether it was handed to the engine; whether the engine <i>accepted</i> it shows in the next state frames (an
 * illegal move is clipped or refused by the server, which then re-sends the turn).</p>
 *
 * <p>{@code gear} is one of {@code walk} (forwards; walking or running, sprinting when allowed), {@code backwards},
 * {@code jump}, the Java client's movement modes.</p>
 */
public final class Commands {

    private Commands() {}

    // -----------------------------------------------------------------------------------------------------------------
    // Requests (browser -> gateway). requestId is optional and echoed in the reply. NON_NULL: null fields are optional.
    // -----------------------------------------------------------------------------------------------------------------

    /** Ready / done for the current phase (lounge, report phases, initiative...). */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Done(String type, String requestId, Boolean done) {}

    /**
     * The movement envelope: every hex the unit can legally end in this turn, in this gear. For a unit that walks on
     * this turn, {@code deployAt}/{@code deployFacing} is where it enters (see {@link Move}). {@code steps} (0.8):
     * the envelope from the end of these steps (see {@link PlanMove}).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MoveOptions(String type, String requestId, int unitId, String gear, Position deployAt,
          Integer deployFacing, List<String> steps) {}

    /**
     * A path to {@code to} (null = stay), ending facing {@code facing} (null = as the path ends). {@code steps} (0.8):
     * steps taken one at a time first, as the Java client's step keys add them — the engine's step types in lower case
     * ({@code forwards}, {@code backwards}, {@code turn_left}, {@code turn_right}, {@code lateral_left}, ...,
     * {@code go_prone}, {@code get_up}, {@code careful_stand}, {@code hull_down}, {@code unjam_rac}); {@code to} then
     * extends the path from where the steps end. {@code attack} (0.8): {@code charge} or {@code dfa} (death from
     * above; jump gear) at unit {@code targetId} — the path then runs to the target's hex and ends with that step, as
     * the Java client's Charge / DFA buttons build it ({@code to} and {@code facing} are ignored).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanMove(String type, String requestId, int unitId, Position to, Integer facing, String gear,
          Position deployAt, Integer deployFacing, List<String> steps, String attack, Integer targetId) {}

    /**
     * Moves the unit along the path {@code planMove} would plan with the same arguments; {@code to} null = stand still.
     * Walk-on deployment (an undeployed unit entering in the movement phase): {@code deployAt} is the deployment hex
     * and {@code deployFacing} the facing it enters with; the path then starts with the engine's DEPLOY step, as the
     * Java client's movement display builds it. {@code clearMinefield} (0.9): instead of moving, spend the turn
     * clearing the minefield of that type in the unit's hex (one of {@code moveEnvelope.clearable}) — the engine's
     * CLEAR_MINEFIELD step, alone on the path, as the Java client's Clear button sends it (the other fields are
     * ignored).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Move(String type, String requestId, int unitId, Position to, Integer facing, String gear,
          Position deployAt, Integer deployFacing, List<String> steps, String attack, Integer targetId,
          String clearMinefield) {}

    /**
     * To-hit numbers for every weapon of the unit against a target unit. {@code twist} / {@code flipArms} (0.8): as if
     * the torso were twisted to that facing, or the arms flipped (the Java firing display's preview). {@code aimAt}
     * (0.8): an aimed shot at this location of the target (its abbreviation, see {@code attackPlan.aimable});
     * {@code called} (0.8): a called shot, {@code high}, {@code low}, {@code left} or {@code right} (TacOps option).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanAttack(String type, String requestId, int unitId, int targetId, Integer twist,
          Boolean flipArms, String aimAt, String called, List<DeclaredFire> declared) {}

    /**
     * Declares weapon fire at a target unit; an empty {@code weaponIds} (or null target) declares no attack, ending the
     * unit's firing turn. {@code twist}: the torso/turret facing to fire from (null = unchanged). {@code flipArms}
     * (0.8): flip the arms to fire backwards (a {@code FlipArmsAction}). {@code declared} (0.9): weapons held at other
     * targets this turn, fired with these in one declaration — as the Java client's Done sends its queued attacks,
     * those at targets in the forward arc first.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Fire(String type, String requestId, int unitId, Integer targetId, List<Integer> weaponIds,
          Integer twist, Boolean flipArms, String aimAt, String called, List<DeclaredFire> declared) {}

    /**
     * Weapons a browser has already declared at another target this turn and holds until the unit fires (0.9): the
     * Java firing display's queue of attacks. In {@code planAttack} the gateway adds them to the seat's game, as that
     * display does with {@code game.addAction}, so the engine's to-hit carries the secondary-target modifier and picks
     * the primary target as it will when resolving; in {@code fire} they are sent with the rest. {@code aimAt} and
     * {@code called} as in {@link Fire}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DeclaredFire(int targetId, List<Integer> weaponIds, String aimAt, String called) {}

    /** Physical attack options (punches, kicks, push) of the unit against an adjacent target unit. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PlanPhysical(String type, String requestId, int unitId, int targetId) {}

    /**
     * Declares one physical attack: {@code attack} is one of the options {@code planPhysical} lists
     * ({@code punch-left}, {@code punch-right}, {@code punch-both}, {@code kick-left}, {@code kick-right}, {@code push},
     * and (0.8) {@code club} with the unit's first club).
     * To declare none, send {@code fire} with no weapons.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Physical(String type, String requestId, int unitId, int targetId, String attack) {}

    /**
     * Ends the unit's turn without orders, as the Java client's Done button does with nothing selected: an empty path
     * in movement, an empty declaration in the attack phases, an empty pre-phase declaration before movement/firing.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Pass(String type, String requestId, int unitId) {}

    /**
     * Switches a weapon's mode (0.8): {@code mode} is one of the weapon's {@code modes} in the attack plan, by name.
     * As the Java client: applied to the seat's copy, then sent with {@code sendModeChange}; a mode that can't switch
     * at once takes effect next round, as the engine decides.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SetMode(String type, String requestId, int unitId, int weaponId, String mode) {}

    /**
     * Loads a weapon with another ammunition bin (0.8): {@code ammoId} is one of the weapon's {@code ammo} choices in
     * the attack plan. As the Java client: loaded in the seat's copy, then sent with {@code sendAmmoChange}.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SetAmmo(String type, String requestId, int unitId, int weaponId, int ammoId) {}

    /** The hexes the unit may deploy to. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DeployOptions(String type, String requestId, int unitId) {}

    /** The seat's minefield allotment for the minefield deployment phase (0.9); answered with a {@link MineAllotment}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MineOptions(String type, String requestId) {}

    /**
     * Lays the seat's minefields (0.9): its turn in the minefield deployment phase. As the Java minefield display's
     * Done, they go to the server in one packet (after the ground objects and fortifications packets, followed by the
     * player's updated allotment), and that packet ends the turn; an empty list lays none. The server adds whatever
     * minefields it is sent, so the gateway first checks them against what that display lets a player place — the
     * allotment, one minefield of a type per hex, only conventional and inferno mines in water, a density the display
     * offers, a vibrabomb setting of 10-200 tons — and refuses the whole order ({@code bad-request}) otherwise.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LayMines(String type, String requestId, List<LaidMine> minefields) {}

    /**
     * One minefield to lay (0.9): its hex, its {@code type} (conventional, command-detonated, vibrabomb, active or
     * inferno), {@code density} (one of {@code mineAllotment.densities}), a vibrabomb's {@code setting} (tons) and a
     * sea mine's {@code depth} (0 = on the surface; conventional and inferno mines in water).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LaidMine(Position at, String type, Integer density, Integer setting, Integer depth) {}

    /** Deploys the unit at {@code at} with {@code facing}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Deploy(String type, String requestId, int unitId, Position at, int facing) {}

    // -----------------------------------------------------------------------------------------------------------------
    // Replies (gateway -> browser)
    // -----------------------------------------------------------------------------------------------------------------

    /** Answer to a command: {@code sent} = handed to the engine; otherwise {@code code} says why not. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Ack(String type, String requestId, String command, boolean sent, String code, String message) {}

    /**
     * {@code canUnjam} (0.8): a jammed autocannon can be cleared this turn (the {@code unjam_rac} step).
     * {@code stances} (0.8): the stance steps the Java client would offer where the path ends — {@code go_prone},
     * {@code get_up}, {@code careful_stand}, {@code hull_down}.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MoveEnvelope(String type, String requestId, int unitId, String gear, int maxMp,
          List<ReachableHex> hexes, boolean canUnjam, List<String> stances, List<MineClearing> clearable) {}

    /**
     * A minefield the unit could clear where it stands (0.9), as the Java client's Clear button offers it (infantry in
     * a hex with a minefield it knows of): the 2d6 roll that clears it ({@code clearOn} or more) and the roll that sets
     * it off ({@code accidentOn} or less), the engine's numbers for the unit (mine engineers and battle armor
     * mine-clearance manipulators do better).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MineClearing(String type, int density, int clearOn, int accidentOn) {}

    /** {@code moveType}: the engine's movement type for the cheapest path there ("walk", "run", "jump", ...). */
    public record ReachableHex(int x, int y, int mp, String moveType, int facing) {}

    /**
     * {@code maxMp} (0.8): the most MP the path may use in its gear (MP left = maxMp - mpUsed); {@code rolls} (0.8):
     * the piloting rolls the path would call for, as the Java client lists them ("5: running into rubble");
     * {@code attack} (0.8): the charge / death from above the path ends with, or null.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MovePlan(String type, String requestId, int unitId, String gear, boolean legal, int mpUsed,
          String moveType, Position end, int facing, List<PlannedStep> steps, int maxMp, List<String> rolls,
          MoveAttack attack) {}

    /**
     * A charge or death from above (0.8), as the Java client previews it before asking to confirm: the engine's
     * to-hit (null when impossible, see {@code toHitText}) and reason, the damage it would deal and the damage the
     * attacker would take.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MoveAttack(String kind, int targetId, Integer toHit, String toHitText, String reason, int damage,
          int damageTaken) {}

    /** One step of a planned path as the engine compiled it ({@code step}: "forwards", "turn_left", ...). */
    public record PlannedStep(int x, int y, int facing, String step, int mpUsed, String moveType, boolean legal) {}

    /**
     * 0.8: {@code secondaryFacing} the torso facing the numbers are for; {@code twists} the facings the torso may turn
     * to now (empty when it can't twist); {@code canFlipArms} / {@code armsFlipped}; {@code arc} the hexes in the
     * forward arc from that facing, as the engine's {@code ComputeArc} decides. Aimed shots (0.8): {@code aimMode}
     * {@code none}, {@code immobile} (the target can't move) or {@code targeting-computer}; {@code aimable} the
     * locations the Java client offers to aim at; {@code aimAt} the one these numbers are for (null = not aimed).
     * Called shots (0.8): {@code calls} the calls allowed against this target (empty when the option is off),
     * {@code called} the one these numbers are for. {@code targets} (0.9): every target of the unit's declaration —
     * the {@code declared} ones and this one — in the order {@code fire} sends them, with the role the engine gives
     * each (see {@link TargetRole}).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AttackPlan(String type, String requestId, int unitId, int targetId, int range,
          List<WeaponOption> weapons, int secondaryFacing, List<Integer> twists, boolean canFlipArms,
          boolean armsFlipped, List<Position> arc, String aimMode, List<String> aimable, String aimAt,
          List<String> calls, String called, List<TargetRole> targets) {}

    /**
     * A target's role among the unit's targets this turn (0.9), from the engine's {@code Compute.getSecondaryTargetMod}
     * with every declared attack in the game: {@code primary} when it takes no secondary-target modifier (the first
     * target in the forward arc, or the only one); otherwise {@code modifier} is that modifier (the rules module's: +1
     * in the forward arc; outside it +1 under the core rules, +2 under Total Warfare), or null when the engine forbids
     * the target as a secondary one;
     * {@code reason} is the engine's description (null for the primary).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record TargetRole(int targetId, boolean primary, Integer modifier, String reason) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PhysicalPlan(String type, String requestId, int unitId, int targetId, List<PhysicalOption> options) {}

    /** One physical attack: the engine's to-hit number (null when impossible/automatic) and damage if it hits. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PhysicalOption(String attack, Integer toHit, String toHitText, String reason, int damage) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record DeployEnvelope(String type, String requestId, int unitId, List<Position> hexes) {}

    /**
     * The seat's minefield allotment (0.9): how many minefields of each type it may still lay (the player's counts, as
     * the Java minefield display reads them; only the types the web client lays), the densities that display offers
     * (30 down to 5), and the vibrabomb setting range in tons.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MineAllotment(String type, String requestId, List<MineCount> mines, List<Integer> densities,
          int minSetting, int maxSetting) {}

    /** How many minefields of a type may be laid (0.9). */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record MineCount(String type, int count) {}

    /**
     * One weapon against the planned target: the engine's to-hit number (null when the shot is impossible or
     * automatic, see {@code toHitText}) and its reason, whether it can fire this phase, and shots left (null = no
     * ammo needed). {@code heat} (0.8): the heat firing it adds, as the engine charges it (modes, rate of fire).
     * {@code aimable} (0.8): the weapon can make an aimed shot in the plan's aiming mode. {@code modes} (0.8): the modes
     * it can switch between (empty when none), {@code mode} the current one; {@code ammo} (0.8): the bins it can be
     * loaded from, {@code ammoId} the one it is loaded from (null without ammo); {@code jammed} (0.8).
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record WeaponOption(int weaponId, String name, String location, Integer toHit, String toHitText,
          String reason, boolean canFire, Integer shotsLeft, int heat, boolean aimable, List<String> modes,
          String mode, List<AmmoChoice> ammo, Integer ammoId, boolean jammed) {}

    /** An ammunition bin a weapon can be loaded from (0.8): its equipment id, the engine's name, shots left. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AmmoChoice(int ammoId, String name, int shots) {}
}
