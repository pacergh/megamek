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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Vector;
import java.util.function.Consumer;
import javax.swing.SwingUtilities;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Nullable;
import megamek.client.ui.SharedUtility;
import megamek.common.CalledShot;
import megamek.common.Hex;
import megamek.common.Player;
import megamek.common.equipment.ICarryable;
import megamek.common.equipment.Minefield;
import megamek.common.units.ConvInfantry;
import megamek.common.units.Infantry;
import megamek.common.units.Terrains;
import megamek.common.LosEffects;
import megamek.common.ManeuverType;
import megamek.common.ToHitData;
import megamek.common.actions.ChargeAttackAction;
import megamek.common.actions.ClubAttackAction;
import megamek.common.actions.DfaAttackAction;
import megamek.common.actions.EntityAction;
import megamek.common.actions.FlipArmsAction;
import megamek.common.actions.KickAttackAction;
import megamek.common.actions.PunchAttackAction;
import megamek.common.actions.PushAttackAction;
import megamek.common.actions.TorsoTwistAction;
import megamek.common.actions.WeaponAttackAction;
import megamek.common.board.Board;
import megamek.common.board.Coords;
import megamek.common.compute.Compute;
import megamek.common.compute.ComputeArc;
import megamek.common.compute.ComputeSideTable;
import megamek.common.enums.AimingMode;
import megamek.common.enums.GamePhase;
import megamek.common.enums.MoveStepType;
import megamek.common.equipment.AmmoMounted;
import megamek.common.equipment.AmmoType;
import megamek.common.equipment.MiscMounted;
import megamek.common.equipment.WeaponMounted;
import megamek.common.game.Game;
import megamek.common.moves.MovePath;
import megamek.common.moves.MoveStep;
import megamek.common.options.OptionsConstants;
import megamek.common.pathfinder.ShortestPathFinder;
import megamek.common.rolls.TargetRoll;
import megamek.common.units.Entity;
import megamek.common.units.Targetable;
import megamek.common.units.EntityMovementMode;
import megamek.common.units.EntityMovementType;
import megamek.common.battleArmor.BattleArmor;
import megamek.common.units.LargeSupportTank;
import megamek.common.units.Mek;
import megamek.common.units.SuperHeavyTank;
import megamek.common.units.Tank;
import megamek.common.units.QuadVee;
import megamek.gateway.Commands.Ack;
import megamek.gateway.Commands.AttackPlan;
import megamek.gateway.Commands.DeclaredFire;
import megamek.gateway.Commands.Deploy;
import megamek.gateway.Commands.DeployEnvelope;
import megamek.gateway.Commands.DeployOptions;
import megamek.gateway.Commands.Done;
import megamek.gateway.Commands.LaidMine;
import megamek.gateway.Commands.LayMines;
import megamek.gateway.Commands.MineAllotment;
import megamek.gateway.Commands.MineClearing;
import megamek.gateway.Commands.MineCount;
import megamek.gateway.Commands.MineOptions;
import megamek.gateway.Commands.Fire;
import megamek.gateway.Commands.Move;
import megamek.gateway.Commands.MoveEnvelope;
import megamek.gateway.Commands.MoveOptions;
import megamek.gateway.Commands.MoveAttack;
import megamek.gateway.Commands.MovePlan;
import megamek.gateway.Commands.Pass;
import megamek.gateway.Commands.PlanAttack;
import megamek.gateway.Commands.PlanMove;
import megamek.gateway.Commands.PlanPhysical;
import megamek.gateway.Commands.Physical;
import megamek.gateway.Commands.PhysicalOption;
import megamek.gateway.Commands.PhysicalPlan;
import megamek.gateway.Commands.PlannedStep;
import megamek.gateway.Commands.ReachableHex;
import megamek.gateway.Commands.SetAmmo;
import megamek.gateway.Commands.SetMode;
import megamek.gateway.Commands.TargetRole;
import megamek.gateway.Commands.AmmoChoice;
import megamek.gateway.Commands.WeaponOption;
import megamek.gateway.ViewModel.Position;
import megamek.logging.MMLogger;

/**
 * Translates a seated browser's requests into what a Java client does: queries run the engine's own client-side code
 * on the seat's game (the path finder behind the Java client's movement envelope and click-to-move, the to-hit
 * calculation behind its firing display), and commands become the seat client's ordinary send methods, which the
 * server validates like any other client's. <b>No rule is decided here</b>: an illegal command is sent anyway and the
 * server refuses or clips it, exactly as for a Java client.
 *
 * <p>Everything runs on the Swing event thread, where the seat client applies server packets, so the game cannot
 * change under a query.</p>
 */
final class CommandHandler {
    private static final MMLogger LOGGER = MMLogger.create(CommandHandler.class);

    /** Request types this handler understands; anything else is not a command. */
    static final List<String> TYPES = List.of("done", "moveOptions", "planMove", "move", "planAttack", "fire",
          "planPhysical", "physical", "pass", "deployOptions", "deploy", "setMode", "setAmmo", "mineOptions",
          "layMines");

    /** The physical attacks offered, as the Java client's physical display offers them for a 'Mek. */
    static final List<String> PHYSICAL_ATTACKS = List.of("punch-left", "punch-right", "kick-left", "kick-right",
          "push");

    private static final ObjectMapper STRICT = new ObjectMapper()
          .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    private final SeatClient client;
    /** Where the request being handled replies to. Only touched on the client thread, one request at a time. */
    private Consumer<String> reply = frame -> { };

    CommandHandler(SeatClient client) {
        this.client = client;
    }

    /** Handles one request asynchronously on the client thread; the reply goes back through {@code replyTo}. */
    void handle(String type, JsonNode request, Consumer<String> replyTo) {
        String requestId = request.path("requestId").asText(null);
        SwingUtilities.invokeLater(() -> {
            reply = replyTo;
            try {
                switch (type) {
                    case "done" -> done(parse(request, Done.class));
                    case "moveOptions" -> moveOptions(parse(request, MoveOptions.class));
                    case "planMove" -> planMove(parse(request, PlanMove.class));
                    case "move" -> move(parse(request, Move.class));
                    case "planAttack" -> planAttack(parse(request, PlanAttack.class));
                    case "fire" -> fire(parse(request, Fire.class));
                    case "planPhysical" -> planPhysical(parse(request, PlanPhysical.class));
                    case "physical" -> physical(parse(request, Physical.class));
                    case "pass" -> pass(parse(request, Pass.class));
                    case "deployOptions" -> deployOptions(parse(request, DeployOptions.class));
                    case "deploy" -> deploy(parse(request, Deploy.class));
                    case "setMode" -> setMode(parse(request, SetMode.class));
                    case "setAmmo" -> setAmmo(parse(request, SetAmmo.class));
                    case "mineOptions" -> mineOptions(parse(request, MineOptions.class));
                    case "layMines" -> layMines(parse(request, LayMines.class));
                    default -> reject(requestId, type, "unknown-request", "Unknown request '" + type + "'");
                }
            } catch (BadRequest e) {
                reject(requestId, type, e.code, e.getMessage());
            } catch (RuntimeException e) {
                LOGGER.error(e, "Seat {}: {} failed", client.getName(), type);
                reject(requestId, type, "failed", String.valueOf(e.getMessage()));
            } finally {
                reply = frame -> { };
            }
        });
    }

    private static <T> T parse(JsonNode request, Class<T> type) throws BadRequest {
        try {
            return STRICT.treeToValue(request, type);
        } catch (Exception e) {
            throw new BadRequest("bad-request", "Malformed " + type.getSimpleName() + ": " + e.getMessage());
        }
    }

    private Game game() {
        return client.getGame();
    }

    private Entity unit(int unitId) throws BadRequest {
        Entity entity = game().getEntity(unitId);
        if (entity == null) {
            throw new BadRequest("no-such-unit", "Unit #" + unitId + " is not in your view of the game");
        }
        return entity;
    }

    /**
     * A unit this seat may order: in its view and its own player's. Orders for anyone else's unit (an ally's, an
     * enemy's, one Princess flies) are refused here rather than sent for the server to drop, so a seat's token drives
     * only its own unit.
     */
    private Entity ownUnit(int unitId) throws BadRequest {
        Entity entity = unit(unitId);
        if (entity.getOwnerId() != client.getLocalPlayerNumber()) {
            throw new BadRequest("not-your-unit", entity.getShortName() + " is not yours to order");
        }
        return entity;
    }

    private void send(Object frame) {
        reply.accept(Frames.toJson(frame));
    }

    private void sent(String requestId, String command) {
        send(new Ack("ack", requestId, command, true, null, null));
    }

    private void reject(String requestId, String command, String code, String message) {
        send(new Ack("ack", requestId, command, false, code, message));
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Commands
    // -----------------------------------------------------------------------------------------------------------------

    private void done(Done request) {
        client.sendDone((request.done() == null) || request.done());
        sent(request.requestId(), "done");
    }

    private void move(Move request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        if (request.clearMinefield() != null) {
            clearMinefield(entity, request.clearMinefield());
            sent(request.requestId(), "move");
            return;
        }
        try (Placement ignored = place(entity, request.deployAt(), request.deployFacing())) {
            MovePath path = plan(entity, request.to(), request.facing(), request.gear(), request.deployAt() != null,
                  request.steps(), request.attack(), request.targetId());
            // As MovementDisplay.ready(): the path is clipped to its legal part before it is sent.
            path.clipToPossible();
            client.moveEntity(entity.getId(), path);
        }
        sent(request.requestId(), "move");
    }

    /**
     * Walk-on deployment, as MovementDisplay does when an undeployed unit is clicked onto a deployment hex: the unit is
     * put on the hex (only in the seat's copy of the game, and only while the path is built; the server places it for
     * real when it accepts the move). A null {@code at} places nothing.
     */
    private Placement place(Entity entity, Position at, Integer facing) throws BadRequest {
        if (at == null) {
            return () -> { };
        }
        if (entity.isDeployed()) {
            throw new BadRequest("bad-request", entity.getShortName() + " is already deployed");
        }
        Coords previousPosition = entity.getPosition();
        int previousBoard = entity.getBoardId();
        int previousFacing = entity.getFacing();
        int previousSecondary = entity.getSecondaryFacing();
        int previousElevation = entity.getElevation();
        int f = (facing == null) ? 0 : facing;
        entity.setPosition(new Coords(at.x(), at.y()));
        entity.setBoardId((previousBoard >= 0) ? previousBoard : 0);
        entity.setFacing(f);
        entity.setSecondaryFacing(f);
        entity.setElevation(0);
        entity.setDeployed(true);
        return () -> {
            entity.setDeployed(false);
            entity.setElevation(previousElevation);
            entity.setFacing(previousFacing);
            entity.setSecondaryFacing(previousSecondary);
            entity.setBoardId(previousBoard);
            entity.setPosition(previousPosition);
        };
    }

    /** Undoes a temporary {@link #place}. */
    private interface Placement extends AutoCloseable {
        @Override
        void close();
    }

    private void fire(Fire request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        Vector<EntityAction> actions = new Vector<>();
        if (request.twist() != null) {
            actions.add(new TorsoTwistAction(entity.getId(), request.twist()));
        }
        if (request.flipArms() != null) {
            actions.add(new FlipArmsAction(entity.getId(), request.flipArms()));
        }
        List<WeaponAttackAction> attacks = new ArrayList<>();
        // 0.9: the weapons held at other targets this turn go out in the same declaration, as the Java client's Done
        // sends its whole queue.
        for (DeclaredFire held : declared(request.declared())) {
            attacks.addAll(weaponAttacks(entity, unit(held.targetId()), held.weaponIds(), held.aimAt(), held.called(),
                  true));
        }
        List<Integer> weaponIds = (request.weaponIds() == null) ? List.of() : request.weaponIds();
        if (!weaponIds.isEmpty()) {
            if (request.targetId() == null) {
                throw new BadRequest("bad-request", "fire with weapons needs a targetId");
            }
            attacks.addAll(weaponAttacks(entity, unit(request.targetId()), weaponIds, request.aimAt(),
                  request.called(), true));
        }
        // The arcs are judged from the torso facing the attack is made with.
        int facing = ((request.twist() != null) && (request.twist() >= 0) && (request.twist() <= 5))
              ? request.twist() : entity.getSecondaryFacing();
        actions.addAll(sendOrder(entity, attacks, facing));
        client.sendAttackData(entity.getId(), actions);
        sent(request.requestId(), "fire");
    }

    private static List<DeclaredFire> declared(@Nullable List<DeclaredFire> declared) {
        return (declared == null) ? List.of() : declared;
    }

    /**
     * The weapon attacks at one target as FiringDisplay.fire builds them: the weapon's linked ammo, the aimed location
     * on each weapon that can aim in this mode. With {@code send}, a called shot is set on each weapon and sent before
     * the attack, as FiringDisplay.applyCalledShot does (it is the weapon's own setting); a preview leaves calls alone.
     */
    private List<WeaponAttackAction> weaponAttacks(Entity entity, Entity target, @Nullable List<Integer> weaponIds,
          @Nullable String aimAtName, @Nullable String called, boolean send) throws BadRequest {
        List<WeaponAttackAction> attacks = new ArrayList<>();
        AimingMode mode = aimingMode(entity, target);
        int aimAt = location(target, aimAtName);
        int call = calledShot(called);
        for (int weaponId : (weaponIds == null) ? List.<Integer>of() : weaponIds) {
            WeaponAttackAction attack = weaponAttack(entity, target, weaponId);
            if ((aimAt != Entity.LOC_NONE) && !mode.isNone()
                  && (entity.getEquipment(weaponId) instanceof WeaponMounted weapon)
                  && Compute.allowAimedShotWith(weapon, mode)) {
                attack.setAimedLocation(aimAt);
                attack.setAimingMode(mode);
            }
            if (send && (call != CalledShot.CALLED_NONE)
                  && (entity.getEquipment(weaponId) instanceof WeaponMounted weapon)) {
                weapon.getCalledShot().setCall(call);
                client.sendCalledShotChange(entity.getId(), weaponId, call);
            }
            attacks.add(attack);
        }
        return attacks;
    }

    /**
     * As FiringDisplay.ready orders the queued attacks before sending them: those at targets in the attacker's forward
     * arc (from torso facing {@code facing}) first, then the rest, each in the order declared.
     */
    private List<WeaponAttackAction> sendOrder(Entity entity, List<WeaponAttackAction> attacks, int facing) {
        List<WeaponAttackAction> front = new ArrayList<>();
        List<WeaponAttackAction> others = new ArrayList<>();
        Entity attacker = entity.getAttackingEntity();
        for (WeaponAttackAction attack : attacks) {
            Targetable target = attack.getTarget(game());
            boolean inFront = (target != null) && (attacker.getPosition() != null)
                  && ComputeArc.isInArc(attacker.getPosition(), facing, target, attacker.getForwardArc());
            (inFront ? front : others).add(attack);
        }
        front.addAll(others);
        return front;
    }

    /**
     * As FiringDisplay.fire queues each declared attack: into the seat's game with {@code game.addAction} (the engine's
     * to-hit reads the game's actions for secondary targets) and its weapon marked as fired this round; both undone
     * afterwards.
     */
    private Placement queue(Entity entity, List<WeaponAttackAction> attacks) {
        List<WeaponMounted> marked = new ArrayList<>();
        for (WeaponAttackAction attack : attacks) {
            game().addAction(attack);
            if ((entity.getEquipment(attack.getWeaponId()) instanceof WeaponMounted weapon)
                  && !weapon.isUsedThisRound()) {
                weapon.setUsedThisRound(true);
                marked.add(weapon);
            }
        }
        return () -> {
            for (WeaponAttackAction attack : attacks) {
                game().removeAction(attack);
            }
            for (WeaponMounted weapon : marked) {
                weapon.setUsedThisRound(false);
            }
        };
    }

    /**
     * A weapon attack as the Java client's firing display builds it: the weapon, its target, and the ammunition the
     * weapon is currently linked to (the server resolves everything else).
     */
    private static WeaponAttackAction weaponAttack(Entity attacker, Entity target, int weaponId) throws BadRequest {
        if (!(attacker.getEquipment(weaponId) instanceof WeaponMounted weapon)) {
            throw new BadRequest("bad-request", "Unit #" + attacker.getId() + " has no weapon #" + weaponId);
        }
        WeaponAttackAction action = new WeaponAttackAction(attacker.getId(), target.getTargetType(), target.getId(),
              weaponId);
        if ((weapon.getLinked() != null) && (weapon.getType().getAmmoType() != AmmoType.AmmoTypeEnum.NA)
              && (weapon.getLinked().getType() instanceof AmmoType)) {
            AmmoMounted ammo = weapon.getLinkedAmmo();
            action.setAmmoId(ammo.getEquipmentNum());
            action.setAmmoMunitionType(ammo.getType().getMunitionType());
            action.setAmmoCarrier(ammo.getEntity().getId());
        }
        return action;
    }

    private void physical(Physical request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        Entity target = unit(request.targetId());
        String attack = (request.attack() == null) ? "" : request.attack();
        Vector<EntityAction> actions = new Vector<>();
        switch (attack) {
            case "punch-left" -> actions.add(punch(entity, target, PunchAttackAction.LEFT));
            case "punch-right" -> actions.add(punch(entity, target, PunchAttackAction.RIGHT));
            // As the Java client's Punch button with both arms able: one BOTH action (the server splits it).
            case "punch-both" -> actions.add(punch(entity, target, PunchAttackAction.BOTH));
            case "club" -> {
                MiscMounted club = entity.getClubs().isEmpty() ? null : entity.getClubs().getFirst();
                if (club == null) {
                    throw new BadRequest("bad-request", entity.getShortName() + " has no club");
                }
                actions.add(new ClubAttackAction(entity.getId(), target.getTargetType(), target.getId(), club,
                      ToHitData.HIT_NORMAL, false));
            }
            case "kick-left" -> actions.add(new KickAttackAction(entity.getId(), target.getTargetType(),
                  target.getId(), KickAttackAction.LEFT));
            case "kick-right" -> actions.add(new KickAttackAction(entity.getId(), target.getTargetType(),
                  target.getId(), KickAttackAction.RIGHT));
            case "push" -> actions.add(new PushAttackAction(entity.getId(), target.getTargetType(), target.getId(),
                  target.getPosition()));
            default -> throw new BadRequest("bad-request", "Unknown physical attack '" + attack + "'");
        }
        client.sendAttackData(entity.getId(), actions);
        sent(request.requestId(), "physical");
    }

    /** The modes a weapon can switch between, as the Java client's mode menu lists them (empty when none). */
    static List<String> modes(WeaponMounted weapon) {
        List<String> modes = new ArrayList<>();
        if (weapon.hasModes() && weapon.isModeSwitchable()) {
            for (int i = 0; i < weapon.getModesCount(); i++) {
                modes.add(weapon.getMode(i).getName());
            }
        }
        return modes;
    }

    /**
     * The bins a weapon can be loaded from, as the Java client's weapon panel offers them: usable ammunition of the
     * weapon's type and rack size that the engine allows it to switch to.
     */
    static List<AmmoChoice> ammoChoices(Entity entity, WeaponMounted weapon) {
        List<AmmoChoice> choices = new ArrayList<>();
        if ((weapon.getType().getAmmoType() == AmmoType.AmmoTypeEnum.NA) || (weapon.getLinkedAmmo() == null)) {
            return choices;
        }
        for (AmmoMounted ammo : entity.getAmmo()) {
            AmmoType type = ammo.getType();
            if (ammo.isAmmoUsable() && AmmoType.canSwitchToAmmo(weapon, type)
                  && (type.getAmmoType() == weapon.getType().getAmmoType())
                  && (type.getRackSize() == weapon.getType().getRackSize())) {
                choices.add(new AmmoChoice(ammo.getEquipmentNum(), ammo.getName(), ammo.getUsableShotsLeft()));
            }
        }
        return choices;
    }

    /** As FiringDisplay.changeMode: switch the weapon on the seat's copy, then send the mode change. */
    private void setMode(SetMode request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        if (!(entity.getEquipment(request.weaponId()) instanceof WeaponMounted weapon)) {
            throw new BadRequest("bad-request", "Unit #" + entity.getId() + " has no weapon #" + request.weaponId());
        }
        int mode = modes(weapon).indexOf(request.mode());
        if (mode < 0) {
            throw new BadRequest("bad-request", weapon.getDesc() + " has no mode '" + request.mode() + "'; one of "
                  + modes(weapon));
        }
        weapon.setMode(mode);
        client.sendModeChange(entity.getId(), request.weaponId(), mode);
        sent(request.requestId(), "setMode");
    }

    /** As the Java weapon panel: load the weapon from that bin on the seat's copy, then send the ammo change. */
    private void setAmmo(SetAmmo request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        if (!(entity.getEquipment(request.weaponId()) instanceof WeaponMounted weapon)) {
            throw new BadRequest("bad-request", "Unit #" + entity.getId() + " has no weapon #" + request.weaponId());
        }
        AmmoMounted ammo = null;
        for (AmmoMounted candidate : entity.getAmmo()) {
            if (candidate.getEquipmentNum() == request.ammoId()) {
                ammo = candidate;
            }
        }
        if ((ammo == null) || ammoChoices(entity, weapon).stream().noneMatch(c -> c.ammoId() == request.ammoId())) {
            throw new BadRequest("bad-request", weapon.getDesc() + " can't be loaded from ammo #" + request.ammoId());
        }
        entity.loadWeapon(weapon, ammo);
        Entity carrier = ammo.getEntity();
        client.sendAmmoChange(entity.getId(), request.weaponId(), carrier.getEquipmentNum(ammo), carrier.getId(), 0);
        sent(request.requestId(), "setAmmo");
    }

    private void pass(Pass request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        Runnable send = passAction(client, game(), entity);
        if (send == null) {
            throw new BadRequest("bad-request", "Nothing to pass in the " + game().getPhase() + " phase");
        }
        send.run();
        sent(request.requestId(), "pass");
    }

    /**
     * What ends {@code entity}'s turn without orders, as the Java client's Done button does with nothing selected:
     * built from the game here (call on the client thread), and safe to run on any thread (the client's send methods
     * synchronize). Null when the phase has no turn to pass.
     */
    static @Nullable Runnable passAction(SeatClient client, Game game, Entity entity) {
        GamePhase phase = game.getPhase();
        int id = entity.getId();
        if (phase.isMovement()) {
            MovePath stay = new MovePath(game, entity);
            return () -> client.moveEntity(id, stay);
        }
        if (phase.isFiring() || phase.isPhysical() || phase.isTargeting() || phase.isOffboard()
              || phase.isPreEndDeclarations() || phase.isInfantryVsInfantryCombat()) {
            return () -> client.sendAttackData(id, new Vector<>());
        }
        if (phase.isPremovement() || phase.isPreFiring()) {
            return () -> client.sendPrePhaseData(id);
        }
        if (phase.isDeployMinefields()) {
            // 0.9: the Java minefield display's Done with nothing placed.
            Runnable lay = minefieldTurn(client, game, new Vector<>());
            return lay;
        }
        return null;
    }

    /**
     * What the Java minefield display's Done sends (built on the client thread, safe to run on any): the ground objects
     * and fortifications packets first (the server drops them once the minefield packet has ended the turn), then the
     * minefields, then the player's updated allotment.
     */
    static Runnable minefieldTurn(SeatClient client, Game game, Vector<Minefield> minefields) {
        Map<Coords, List<ICarryable>> groundObjects = new java.util.HashMap<>(game.getGroundObjects());
        return () -> {
            client.sendDeployGroundObjects(groundObjects);
            client.sendDeployFortifications(new Vector<>());
            client.sendDeployMinefields(minefields);
            client.sendPlayerInfo();
        };
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Minefields (0.9)
    // -----------------------------------------------------------------------------------------------------------------

    /** The minefield types the web client lays, as the Java minefield display's buttons offer them. */
    static final List<String> LAYABLE = List.of("conventional", "command-detonated", "vibrabomb", "active", "inferno");

    /** The densities the Java display's density dialog offers, highest first. */
    static final List<Integer> DENSITIES = List.of(30, 25, 20, 15, 10, 5);

    /** The vibrabomb setting the Java display's setting dialog accepts, in tons. */
    static final int MIN_SETTING = 10;
    static final int MAX_SETTING = 200;

    private void mineOptions(MineOptions request) {
        Player player = client.getLocalPlayer();
        List<MineCount> mines = new ArrayList<>();
        for (String type : LAYABLE) {
            int count = (player == null) ? 0 : player.getMinefieldCount(ViewModelBuilder.MINE_TYPES.indexOf(type));
            if (count > 0) {
                mines.add(new MineCount(type, count));
            }
        }
        send(new MineAllotment("mineAllotment", request.requestId(), mines, DENSITIES, MIN_SETTING, MAX_SETTING));
    }

    /**
     * As the Java minefield display: each minefield is created and added to the seat's game, the player's allotment
     * counted down, and Done sends them (see {@link #minefieldTurn}). The server adds whatever it is sent, so the
     * display's own limits are checked first and a minefield it wouldn't let a player place refuses the whole order.
     */
    private void layMines(LayMines request) throws BadRequest {
        Player player = client.getLocalPlayer();
        if (player == null) {
            throw new BadRequest("bad-request", "No player for this seat");
        }
        if (!game().getPhase().isDeployMinefields()) {
            throw new BadRequest("bad-request", "Minefields are laid in the minefield deployment phase, not the "
                  + game().getPhase());
        }
        List<LaidMine> laid = (request.minefields() == null) ? List.of() : request.minefields();
        Vector<Minefield> minefields = new Vector<>();
        java.util.Map<Integer, Integer> left = new java.util.HashMap<>();
        for (LaidMine mine : laid) {
            minefields.add(minefield(player, mine, left, minefields));
        }
        for (Minefield mf : minefields) {
            mf.setWeaponDelivered(false);
            game().addMinefield(mf);
            player.setMinefieldCount(mf.getType(), player.getMinefieldCount(mf.getType()) - 1);
        }
        minefieldTurn(client, game(), minefields).run();
        sent(request.requestId(), "layMines");
    }

    /** One minefield as DeployMinefieldDisplay.deployMinefield creates it, after the checks that display makes. */
    private Minefield minefield(Player player, LaidMine mine, java.util.Map<Integer, Integer> left,
          List<Minefield> earlier) throws BadRequest {
        if ((mine.at() == null) || (mine.type() == null)) {
            throw new BadRequest("bad-request", "A minefield needs a hex and a type");
        }
        if (!LAYABLE.contains(mine.type())) {
            throw new BadRequest("bad-request", "Unknown minefield type '" + mine.type() + "'; one of " + LAYABLE);
        }
        int type = ViewModelBuilder.MINE_TYPES.indexOf(mine.type());
        Coords coords = new Coords(mine.at().x(), mine.at().y());
        Board board = game().getBoard(0);
        if ((board == null) || !board.contains(coords)) {
            throw new BadRequest("bad-request", "Hex " + coords.getBoardNum() + " is not on the map");
        }
        int remaining = left.computeIfAbsent(type, player::getMinefieldCount);
        if (remaining <= 0) {
            throw new BadRequest("bad-request", "No " + mine.type() + " minefields left to lay");
        }
        left.put(type, remaining - 1);
        // As the display: one minefield of a type per hex.
        boolean taken = game().getMinefields(coords).stream().anyMatch(mf -> mf.getType() == type)
              || earlier.stream().anyMatch(mf -> (mf.getType() == type) && mf.getCoords().equals(coords));
        if (taken) {
            throw new BadRequest("bad-request", "Hex " + coords.getBoardNum() + " already has a " + mine.type()
                  + " minefield");
        }
        Hex hex = board.getHex(coords);
        boolean sea = (hex != null) && hex.containsTerrain(Terrains.WATER);
        if (sea && (type != Minefield.TYPE_CONVENTIONAL) && (type != Minefield.TYPE_INFERNO)) {
            throw new BadRequest("bad-request", "Only conventional and inferno minefields can be laid in water");
        }
        int density = (mine.density() == null) ? DENSITIES.getFirst() : mine.density();
        if (!DENSITIES.contains(density)) {
            throw new BadRequest("bad-request", "Density must be one of " + DENSITIES);
        }
        int depth = (mine.depth() == null) ? 0 : mine.depth();
        if (sea && ((depth < 0) || (depth > hex.depth()))) {
            throw new BadRequest("bad-request", "A sea mine's depth must be 0-" + hex.depth());
        }
        return switch (type) {
            case Minefield.TYPE_VIBRABOMB -> {
                int setting = (mine.setting() == null) ? -1 : mine.setting();
                if ((setting < MIN_SETTING) || (setting > MAX_SETTING)) {
                    throw new BadRequest("bad-request", "A vibrabomb needs a setting of " + MIN_SETTING + "-"
                          + MAX_SETTING + " tons");
                }
                yield Minefield.createMinefield(coords, player.getId(), type, density, setting);
            }
            case Minefield.TYPE_ACTIVE -> Minefield.createMinefield(coords, player.getId(), type, density);
            default -> Minefield.createMinefield(coords, player.getId(), type, density, sea, sea ? depth : 0);
        };
    }

    /**
     * The minefields the unit could clear where it stands, as MovementDisplay enables its Clear button (infantry, in a
     * hex with a minefield it knows of) and words its dialog: the clear and accident numbers for the unit.
     */
    List<MineClearing> clearable(Entity entity) {
        List<MineClearing> clearable = new ArrayList<>();
        if (!(entity instanceof Infantry) || (entity.getPosition() == null)
              || !game().containsMinefield(entity.getPosition())) {
            return clearable;
        }
        int clear = Minefield.CLEAR_NUMBER_INFANTRY;
        int boom = Minefield.CLEAR_NUMBER_INFANTRY_ACCIDENT;
        if ((entity instanceof ConvInfantry inf) && inf.hasSpecialization(ConvInfantry.MINE_ENGINEERS)) {
            clear = Minefield.CLEAR_NUMBER_INF_ENG;
            boom = Minefield.CLEAR_NUMBER_INF_ENG_ACCIDENT;
        }
        if ((entity instanceof BattleArmor ba) && ba.getLeftManipulatorName()
              .equals(BattleArmor.MANIPULATOR_TYPE_STRINGS[BattleArmor.MANIPULATOR_BASIC_MINE_CLEARANCE])) {
            clear = Minefield.CLEAR_NUMBER_BA_SWEEPER;
            boom = Minefield.CLEAR_NUMBER_BA_SWEEPER_ACCIDENT;
        }
        for (Minefield mf : game().getMinefields(entity.getPosition())) {
            clearable.add(new MineClearing(ViewModelBuilder.mineType(mf.getType()), mf.getDensity(), clear, boom));
        }
        return clearable;
    }

    /** As MovementDisplay's Clear button: a fresh path with only the CLEAR_MINEFIELD step on that minefield, sent. */
    private void clearMinefield(Entity entity, String type) throws BadRequest {
        if (clearable(entity).stream().noneMatch(c -> c.type().equals(type))) {
            throw new BadRequest("bad-request", entity.getShortName() + " has no " + type
                  + " minefield to clear where it stands");
        }
        Minefield minefield = game().getMinefields(entity.getPosition()).stream()
              .filter(mf -> ViewModelBuilder.mineType(mf.getType()).equals(type)).findFirst().orElseThrow();
        MovePath path = new MovePath(game(), entity);
        path.addStep(MoveStepType.CLEAR_MINEFIELD, minefield);
        path.clipToPossible();
        client.moveEntity(entity.getId(), path);
    }

    private static PunchAttackAction punch(Entity entity, Entity target, int arm) {
        return new PunchAttackAction(entity.getId(), target.getTargetType(), target.getId(), arm, false, false,
              false);
    }

    private void deploy(Deploy request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        if (request.at() == null) {
            throw new BadRequest("bad-request", "deploy needs a hex");
        }
        int boardId = entity.getBoardId();
        client.deploy(entity.getId(), new Coords(request.at().x(), request.at().y()),
              (boardId >= 0) ? boardId : 0, request.facing(), 0, List.of(), false);
        sent(request.requestId(), "deploy");
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Queries
    // -----------------------------------------------------------------------------------------------------------------

    private void moveOptions(MoveOptions request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        try (Placement ignored = place(entity, request.deployAt(), request.deployFacing())) {
            moveOptions(request, entity, request.deployAt() != null);
        }
    }

    private void moveOptions(MoveOptions request, Entity entity, boolean walkOn) throws BadRequest {
        String gear = gear(request.gear());
        if ((entity.getPosition() == null) || entity.isAero()) {
            throw new BadRequest("unsupported", "No movement envelope for " + entity.getShortName()
                  + (entity.isAero() ? " (aerospace movement is not supported yet)" : " (not on the board)"));
        }
        // As MovementDisplay.computeSimpleMovementEnvelope: a one-to-all shortest-path search from the unit (or from
        // where the steps taken so far end).
        MovePath start = new MovePath(game(), entity);
        if ("jump".equals(gear)) {
            start.addStep(MoveStepType.START_JUMP);
        }
        if (walkOn) {
            start.addStep(MoveStepType.DEPLOY);
        }
        addSteps(start, request.steps());
        int maxMp = maxMp(entity, gear);
        ShortestPathFinder finder = ShortestPathFinder.newInstanceOfOneToAll(maxMp, stepType(gear), game());
        finder.run(start);
        List<ReachableHex> hexes = new ArrayList<>();
        for (Map.Entry<Coords, MovePath> entry : finder.getAllComputedPaths().entrySet()) {
            MovePath path = entry.getValue();
            if (path.isMoveLegal()) {
                Coords c = entry.getKey();
                hexes.add(new ReachableHex(c.getX(), c.getY(), path.countMp("jump".equals(gear)),
                      moveType(path.getLastStepMovementType()), path.getFinalFacing()));
            }
        }
        hexes.sort((a, b) -> (a.y() != b.y()) ? Integer.compare(a.y(), b.y()) : Integer.compare(a.x(), b.x()));
        // As MovementDisplay.updateRACButton: a jammed autocannon, walking or backing up (the server checks the MP).
        boolean canUnjam = entity.canUnjamRAC() && !"jump".equals(gear);
        send(new MoveEnvelope("moveEnvelope", request.requestId(), entity.getId(), gear, maxMp, hexes, canUnjam,
              stances(game(), entity, start), clearable(entity)));
    }

    /**
     * As MovementDisplay.updateProneButtons, judged where the path ends: prone → stand up (or a careful stand, with
     * the TacOps option and more than 2 walking MP) and hull down; hull down → stand up (unless the 'Mek can't from
     * there) and go prone; standing → go prone ('Meks) and hull down when the unit can (its own rules, incl. the TacOps
     * option). A vehicle's fortified-hex check is left to its canGoHullDown and the server.
     */
    static List<String> stances(Game game, Entity entity, MovePath path) {
        List<String> stances = new ArrayList<>();
        if (!entity.isDeployed()) {
            return stances;
        }
        boolean mek = entity instanceof Mek;
        boolean free = !entity.isImmobile() && !entity.isStuck();
        boolean careful = game.getOptions().booleanOption(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_CAREFUL_STAND)
              && (entity.getWalkMP() > 2);
        if (path.getFinalProne()) {
            if (free) {
                stances.add("get_up");
                if (careful) {
                    stances.add("careful_stand");
                }
            }
            stances.add("hull_down");
        } else if (path.getFinalHullDown()) {
            if (free && !(mek && ((Mek) entity).cannotStandUpFromHullDown())) {
                stances.add("get_up");
            }
            if (free && mek) {
                stances.add("go_prone");
            }
        } else {
            if (free && mek) {
                stances.add("go_prone");
            }
            if (entity.canGoHullDown()) {
                stances.add("hull_down");
            }
        }
        return stances;
    }

    private void planMove(PlanMove request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        try (Placement ignored = place(entity, request.deployAt(), request.deployFacing())) {
            planMove(request, entity, request.deployAt() != null);
        }
    }

    private void planMove(PlanMove request, Entity entity, boolean walkOn) throws BadRequest {
        String gear = gear(request.gear());
        MovePath path = plan(entity, request.to(), request.facing(), gear, walkOn, request.steps(), request.attack(),
              request.targetId());
        List<PlannedStep> steps = new ArrayList<>();
        Vector<MoveStep> stepVector = path.getStepVector();
        for (int i = 0; i < stepVector.size(); i++) {
            MoveStep step = stepVector.get(i);
            EntityMovementType type = step.getMovementType(i == stepVector.size() - 1);
            Coords at = step.getPosition();
            steps.add(new PlannedStep(at.getX(), at.getY(), step.getFacing(),
                  step.getType().name().toLowerCase(Locale.ROOT), step.getMpUsed(), moveType(type),
                  type != EntityMovementType.MOVE_ILLEGAL));
        }
        Coords end = path.getFinalCoords();
        boolean legal = path.isMoveLegal() && steps.stream().allMatch(PlannedStep::legal);
        List<String> rolls = new ArrayList<>();
        // SharedUtility clips the path it checks, so give it a copy (as MovementDisplay does).
        for (TargetRoll roll : SharedUtility.getPSRList(path.clone())) {
            rolls.add(roll.getValueAsString() + ": " + roll.getDesc());
        }
        send(new MovePlan("movePlan", request.requestId(), entity.getId(), gear, legal, path.getMpUsed(),
              moveType(path.getLastStepMovementType()), (end == null) ? null : new Position(end.getX(), end.getY()),
              path.getFinalFacing(), steps, path.getMaxMP(), rolls, moveAttack(entity, path, request.attack(),
                    request.targetId())));
    }

    /**
     * The charge / death-from-above preview MovementDisplay shows before it asks to confirm: the engine's to-hit for
     * the path (computed on a copy — it compiles and clips the path it is given), the damage dealt and taken.
     */
    private @Nullable MoveAttack moveAttack(Entity entity, MovePath path, @Nullable String attack,
          @Nullable Integer targetId) throws BadRequest {
        if (attack == null) {
            return null;
        }
        Entity target = unit(targetId);
        ToHitData toHit;
        int damage;
        int taken;
        if ("charge".equals(attack)) {
            boolean tacOps = game().getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_CHARGE_DAMAGE);
            toHit = new ChargeAttackAction(entity.getId(), target.getTargetType(), target.getId(), target.getPosition())
                  .toHit(game(), path.clone());
            damage = ChargeAttackAction.getDamageFor(entity, tacOps, path.getHexesMoved());
            taken = ChargeAttackAction.getDamageTakenBy(entity, target, tacOps, path.getHexesMoved());
        } else {
            toHit = DfaAttackAction.toHit(game(), entity.getId(), target, path.clone());
            damage = DfaAttackAction.getDamageFor(entity, target.isConventionalInfantry());
            taken = DfaAttackAction.getDamageTakenBy(entity);
        }
        int value = toHit.getValue();
        boolean automatic = (value == TargetRoll.IMPOSSIBLE) || (value == TargetRoll.AUTOMATIC_FAIL)
              || (value == TargetRoll.AUTOMATIC_SUCCESS);
        return new MoveAttack(attack, target.getId(), automatic ? null : value, toHit.getValueAsString(),
              toHit.getDesc(), damage, taken);
    }

    /**
     * A charge or death from above, as MovementDisplay builds one: the path finder extends the path to the target's
     * hex with the CHARGE / DFA step type (a DFA jumps: START_JUMP first), the last step is swapped for that step if the
     * finder didn't end with it, and the target is put on it — the server builds the attack from it.
     */
    private MovePath attackPath(Entity entity, String gearName, boolean walkOn, @Nullable List<String> stepsFirst,
          String attack, @Nullable Integer targetId) throws BadRequest {
        if (!List.of("charge", "dfa").contains(attack)) {
            throw new BadRequest("bad-request", "attack must be charge or dfa");
        }
        if (targetId == null) {
            throw new BadRequest("bad-request", "a " + attack + " needs a targetId");
        }
        Entity target = unit(targetId);
        if (target.getPosition() == null) {
            throw new BadRequest("bad-request", target.getShortName() + " is not on the board");
        }
        MoveStepType type = "charge".equals(attack) ? MoveStepType.CHARGE : MoveStepType.DFA;
        String gear = "dfa".equals(attack) ? "jump" : gear(gearName);
        MovePath path = new MovePath(game(), entity);
        if ("jump".equals(gear)) {
            path.addStep(MoveStepType.START_JUMP);
        }
        if (walkOn) {
            path.addStep(MoveStepType.DEPLOY);
        }
        addSteps(path, stepsFirst);
        Coords dest = target.getPosition();
        path.findPathTo(dest, type);
        if (dest.equals(path.getFinalCoords()) && (path.getLastStep() != null)
              && (path.getLastStep().getType() != type)) {
            path.removeLastStep();
            path.addStep(type);
        }
        if ((path.getLastStep() != null) && (path.getLastStep().getType() == type)) {
            path.getLastStep().setTarget(target);
        }
        return path;
    }

    /** Step types a browser may add one at a time (movement-phase steps of ground units; jumps come from the gear). */
    static final List<String> STEP_TYPES = List.of("forwards", "backwards", "turn_left", "turn_right", "lateral_left",
          "lateral_right", "lateral_left_backwards", "lateral_right_backwards", "go_prone", "get_up", "careful_stand",
          "hull_down", "unjam_rac");

    /** Appends the requested steps, as the Java client's step keys and stance buttons do ({@code MovePath.addStep}). */
    private static void addSteps(MovePath path, @Nullable List<String> steps) throws BadRequest {
        if (steps == null) {
            return;
        }
        for (String step : steps) {
            if (!STEP_TYPES.contains(step)) {
                throw new BadRequest("bad-request", "Unknown step '" + step + "'; one of " + STEP_TYPES);
            }
            path.addStep(MoveStepType.valueOf(step.toUpperCase(Locale.ROOT)));
        }
    }

    /**
     * The path the Java client builds for a click on {@code to}: the engine's A* path finder in the chosen gear, then
     * turns to the requested facing. {@code to} null (or the unit's own hex) plans only the turns. A walk-on unit
     * (already {@link #place placed}) starts with the DEPLOY step.
     */
    private MovePath plan(Entity entity, Position to, Integer facing, String gearName, boolean walkOn,
          @Nullable List<String> stepsFirst) throws BadRequest {
        return plan(entity, to, facing, gearName, walkOn, stepsFirst, null, null);
    }

    private MovePath plan(Entity entity, Position to, Integer facing, String gearName, boolean walkOn,
          @Nullable List<String> stepsFirst, @Nullable String attack, @Nullable Integer targetId) throws BadRequest {
        if (attack != null) {
            return attackPath(entity, gearName, walkOn, stepsFirst, attack, targetId);
        }
        String gear = gear(gearName);
        if (entity.getPosition() == null) {
            throw new BadRequest("unsupported", entity.getShortName() + " is not on the board (walk-on units need "
                  + "deployAt)");
        }
        MovePath path = new MovePath(game(), entity);
        boolean stepped = (stepsFirst != null) && !stepsFirst.isEmpty();
        if ((to == null) && (facing == null) && !walkOn && !stepped) {
            return path;
        }
        // As MovementDisplay.addDeploymentToMovePath: a jump is declared before the walk-on DEPLOY step.
        if ("jump".equals(gear)) {
            path.addStep(MoveStepType.START_JUMP);
        }
        if (walkOn) {
            path.addStep(MoveStepType.DEPLOY);
        }
        addSteps(path, stepsFirst);
        if (to != null) {
            Coords dest = new Coords(to.x(), to.y());
            // As MovementDisplay.extendPathTo: the path finder extends the path from where it ends.
            Coords from = (path.getFinalCoords() != null) ? path.getFinalCoords() : entity.getPosition();
            if (!dest.equals(from)) {
                path.findPathTo(dest, stepType(gear));
            }
        }
        if ((facing != null) && (facing != path.getFinalFacing())) {
            if ((facing < 0) || (facing > 5)) {
                throw new BadRequest("bad-request", "facing must be 0-5");
            }
            path.rotatePathfinder(facing, false, ManeuverType.MAN_NONE);
        }
        return path;
    }

    private void planAttack(PlanAttack request) throws BadRequest {
        Entity attacker = ownUnit(request.unitId());
        Entity target = unit(request.targetId());
        // As FiringDisplay enables its twist and flip buttons (before any preview changes the unit).
        boolean crewActive = (attacker.getCrew() != null) && attacker.getCrew().isActive();
        List<Integer> twists = new ArrayList<>();
        if (!attacker.getAlreadyTwisted() && attacker.canChangeSecondaryFacing() && crewActive) {
            for (int f = 0; f < 6; f++) {
                if (attacker.isValidSecondaryFacing(f)) {
                    twists.add(f);
                }
            }
        }
        boolean canFlip = !attacker.getAlreadyTwisted() && attacker.canFlipArms();
        List<WeaponAttackAction> declared = new ArrayList<>();
        for (DeclaredFire held : declared(request.declared())) {
            declared.addAll(weaponAttacks(attacker, unit(held.targetId()), held.weaponIds(), held.aimAt(),
                  held.called(), false));
        }
        try (Placement ignored = aim(attacker, request.twist(), request.flipArms())) {
            planAttack(request, attacker, target, twists, canFlip, declared);
        }
    }

    /**
     * Each target's role as the engine will resolve the declaration: the declared attacks and one at {@code target},
     * in the order {@code fire} sends them, are put in the seat's game while {@code Compute.getSecondaryTargetMod}
     * judges every target (the attack at {@code target} stands for whichever of its weapons fire; the modifier only
     * depends on the targets).
     */
    private List<TargetRole> targetRoles(Entity attacker, Entity target, List<WeaponAttackAction> declared) {
        List<WeaponAttackAction> all = new ArrayList<>(declared);
        if (!attacker.getWeaponList().isEmpty()) {
            all.add(new WeaponAttackAction(attacker.getId(), target.getTargetType(), target.getId(),
                  attacker.getEquipmentNum(attacker.getWeaponList().getFirst())));
        }
        List<WeaponAttackAction> order = sendOrder(attacker, all, attacker.getSecondaryFacing());
        List<TargetRole> roles = new ArrayList<>();
        for (WeaponAttackAction attack : order) {
            game().addAction(attack);
        }
        try {
            List<Integer> seen = new ArrayList<>();
            for (WeaponAttackAction attack : order) {
                Targetable t = attack.getTarget(game());
                if ((t == null) || seen.contains(t.getId())) {
                    continue;
                }
                seen.add(t.getId());
                ToHitData mod = Compute.getSecondaryTargetMod(game(), attacker.getAttackingEntity(), t);
                if (mod == null) {
                    roles.add(new TargetRole(t.getId(), true, 0, null));
                } else {
                    boolean impossible = mod.getValue() == TargetRoll.IMPOSSIBLE;
                    roles.add(new TargetRole(t.getId(), false, impossible ? null : mod.getValue(), mod.getDesc()));
                }
            }
        } finally {
            for (WeaponAttackAction attack : order) {
                game().removeAction(attack);
            }
        }
        return roles;
    }

    /**
     * Twists the torso and/or flips the arms in the seat's copy while the to-hit numbers are computed, as the Java
     * firing display applies them to its own copy before previewing; the facing and arms are put back afterwards.
     */
    private static Placement aim(Entity entity, @Nullable Integer twist, @Nullable Boolean flipArms)
          throws BadRequest {
        if ((twist == null) && (flipArms == null)) {
            return () -> { };
        }
        if ((twist != null) && ((twist < 0) || (twist > 5))) {
            throw new BadRequest("bad-request", "twist must be a facing 0-5");
        }
        int previousFacing = entity.getSecondaryFacing();
        boolean previousFlip = entity.getArmsFlipped();
        if (twist != null) {
            entity.setSecondaryFacing(twist, false);
        }
        if (flipArms != null) {
            entity.setArmsFlipped(flipArms, false);
        }
        return () -> {
            entity.setArmsFlipped(previousFlip, false);
            entity.setSecondaryFacing(previousFacing, false);
        };
    }

    private void planAttack(PlanAttack request, Entity attacker, Entity target, List<Integer> twists,
          boolean canFlip, List<WeaponAttackAction> declared) throws BadRequest {
        AimingMode mode = aimingMode(attacker, target);
        int aimAt = location(target, request.aimAt());
        int call = calledShot(request.called());
        List<WeaponOption> weapons = new ArrayList<>();
        int[] cover = { LosEffects.COVER_NONE };
        // 0.9: the attacks already declared this turn are in the game while the engine computes these numbers, in the
        // order they will be sent, as the Java firing display has them.
        try (Placement ignored = queue(attacker, sendOrder(attacker, declared, attacker.getSecondaryFacing()))) {
            weaponOptions(attacker, target, mode, aimAt, call, weapons, cover);
        }
        int range = ((attacker.getPosition() == null) || (target.getPosition() == null)) ? -1
              : Compute.effectiveDistance(game(), attacker, target);
        send(new AttackPlan("attackPlan", request.requestId(), attacker.getId(), target.getId(), range, weapons,
              attacker.getSecondaryFacing(), twists, canFlip, attacker.getArmsFlipped(), forwardArc(attacker),
              aimModeName(mode), aimableLocations(attacker, target, mode, cover[0]),
              (aimAt == Entity.LOC_NONE) ? null : target.getLocationAbbr(aimAt), calls(target),
              (call == CalledShot.CALLED_NONE) ? null : request.called(), targetRoles(attacker, target, declared)));
    }

    /** Every weapon's to-hit against the target, as the firing display lists them; {@code cover} gets the first's. */
    private void weaponOptions(Entity attacker, Entity target, AimingMode mode, int aimAt, int call,
          List<WeaponOption> weapons, int[] cover) {
        boolean firstWeapon = true;
        for (WeaponMounted weapon : attacker.getWeaponList()) {
            int weaponId = attacker.getEquipmentNum(weapon);
            boolean aimable = !mode.isNone() && Compute.allowAimedShotWith(weapon, mode);
            // A called shot is set on the weapon itself (as the Java client does on its copy), then put back.
            int previousCall = weapon.getCalledShot().getCall();
            weapon.getCalledShot().setCall(call);
            ToHitData toHit = (aimable && (aimAt != Entity.LOC_NONE))
                  ? WeaponAttackAction.toHit(game(), attacker.getId(), target, weaponId, aimAt, mode, false)
                  : WeaponAttackAction.toHit(game(), attacker.getId(), target, weaponId, false);
            weapon.getCalledShot().setCall(previousCall);
            if (firstWeapon) {
                // As FiringDisplay hands the aimed-shot dialog the cover of its to-hit data.
                cover[0] = toHit.getCover();
                firstWeapon = false;
            }
            int value = toHit.getValue();
            boolean automatic = (value == TargetRoll.IMPOSSIBLE) || (value == TargetRoll.AUTOMATIC_FAIL)
                  || (value == TargetRoll.AUTOMATIC_SUCCESS);
            Integer shots = null;
            if ((weapon.getType().getAmmoType() != AmmoType.AmmoTypeEnum.NA) && (weapon.getLinked() != null)) {
                shots = weapon.getLinked().getUsableShotsLeft();
            }
            weapons.add(new WeaponOption(weaponId, weapon.getDesc(), attacker.getLocationAbbr(weapon.getLocation()),
                  automatic ? null : value, toHit.getValueAsString(), toHit.getDesc(),
                  weapon.canFire() && !weapon.isUsedThisRound(), shots, weapon.getCurrentHeat(), aimable,
                  modes(weapon), (weapon.hasModes() && weapon.isModeSwitchable()) ? weapon.curMode().getName() : null,
                  ammoChoices(attacker, weapon),
                  (weapon.getLinkedAmmo() != null) ? weapon.getLinkedAmmo().getEquipmentNum() : null,
                  weapon.isJammed()));
        }
    }

    /** As AimedShotHandler.setAimingMode: a targeting computer in aimed mode, or a target that can't move. */
    static AimingMode aimingMode(Entity attacker, Entity target) {
        if (attacker instanceof BattleArmor) {
            return AimingMode.NONE;
        }
        if (attacker.hasAimModeTargComp()
              && ((target instanceof Mek) || (target instanceof Tank) || (target instanceof BattleArmor))) {
            return AimingMode.TARGETING_COMPUTER;
        }
        if ((target.isImmobile() && ((target instanceof Mek) || (target instanceof Tank)))
              || target.isBuildingEntityOrGunEmplacement()) {
            return AimingMode.IMMOBILE;
        }
        return AimingMode.NONE;
    }

    static String aimModeName(AimingMode mode) {
        return mode.isTargetingComputer() ? "targeting-computer" : mode.isImmobile() ? "immobile" : "none";
    }

    /**
     * The locations the Java client's aimed-shot dialog offers (AimedShotHandler.createEnabledMask): every location of
     * the target but a vehicle's body, a missing turret and the side it can't be seen from (standard vehicles), a
     * battle armor squad slot, a 'Mek's locations hidden by partial cover, and the head for a targeting computer.
     * None when no aimed shot is possible. (Large support and super-heavy vehicles keep all their sides here.)
     */
    static List<String> aimableLocations(Entity attacker, Entity target, AimingMode mode, int cover) {
        if (mode.isNone()) {
            return List.of();
        }
        boolean[] mask = new boolean[target.locations()];
        java.util.Arrays.fill(mask, true);
        int side = ComputeSideTable.sideTable(attacker, target);
        if (target instanceof Tank tank) {
            mask[Tank.LOC_BODY] = false;
            if (tank.hasNoTurret() && (tank.getLocTurret() >= 0) && (tank.getLocTurret() < mask.length)) {
                mask[tank.getLocTurret()] = false;
            }
            if (!(target instanceof LargeSupportTank) && !(target instanceof SuperHeavyTank)) {
                if (side == ToHitData.SIDE_LEFT) {
                    mask[Tank.LOC_RIGHT] = false;
                } else if (side == ToHitData.SIDE_RIGHT) {
                    mask[Tank.LOC_LEFT] = false;
                } else if (side == ToHitData.SIDE_REAR) {
                    mask[Tank.LOC_FRONT] = false;
                } else if (side == ToHitData.SIDE_FRONT) {
                    mask[Tank.LOC_REAR] = false;
                }
            }
        }
        if (target instanceof BattleArmor) {
            mask[BattleArmor.LOC_SQUAD] = false;
        }
        if (target instanceof Mek) {
            if ((cover & LosEffects.COVER_HORIZONTAL) != 0) {
                mask[Mek.LOC_LEFT_LEG] = false;
                mask[Mek.LOC_RIGHT_LEG] = false;
            }
            boolean front = side == ToHitData.SIDE_FRONT;
            if ((cover & LosEffects.COVER_LOW_LEFT) != 0) {
                mask[front ? Mek.LOC_RIGHT_LEG : Mek.LOC_LEFT_LEG] = false;
            }
            if ((cover & LosEffects.COVER_LOW_RIGHT) != 0) {
                mask[front ? Mek.LOC_LEFT_LEG : Mek.LOC_RIGHT_LEG] = false;
            }
            if ((cover & LosEffects.COVER_LEFT) != 0) {
                mask[front ? Mek.LOC_RIGHT_ARM : Mek.LOC_LEFT_ARM] = false;
                mask[front ? Mek.LOC_RIGHT_TORSO : Mek.LOC_LEFT_TORSO] = false;
            }
            if ((cover & LosEffects.COVER_RIGHT) != 0) {
                mask[front ? Mek.LOC_LEFT_ARM : Mek.LOC_RIGHT_ARM] = false;
                mask[front ? Mek.LOC_LEFT_TORSO : Mek.LOC_RIGHT_TORSO] = false;
            }
            if (mode.isTargetingComputer()) {
                // Can't target the head with a targeting computer (TW p.143).
                mask[Mek.LOC_HEAD] = false;
            }
        }
        List<String> locations = new ArrayList<>();
        for (int loc = 0; loc < mask.length; loc++) {
            if (mask[loc]) {
                locations.add(target.getLocationAbbr(loc));
            }
        }
        return locations;
    }

    /** A target location by its abbreviation (null = none); unknown ones are a bad request. */
    private static int location(Entity target, @Nullable String abbr) throws BadRequest {
        if (abbr == null) {
            return Entity.LOC_NONE;
        }
        for (int loc = 0; loc < target.locations(); loc++) {
            if (abbr.equals(target.getLocationAbbr(loc))) {
                return loc;
            }
        }
        throw new BadRequest("bad-request", target.getShortName() + " has no location '" + abbr + "'");
    }

    static final List<String> CALLS = List.of("high", "low", "left", "right");

    /** A called shot by name (null = none): CalledShot.CALLED_HIGH ... CALLED_RIGHT. */
    private static int calledShot(@Nullable String called) throws BadRequest {
        if (called == null) {
            return CalledShot.CALLED_NONE;
        }
        int i = CALLS.indexOf(called);
        if (i < 0) {
            throw new BadRequest("bad-request", "called must be one of " + CALLS);
        }
        return CalledShot.CALLED_HIGH + i;
    }

    /** The calls allowed against the target when the TacOps called-shots option is on (CalledShot.isValid). */
    private List<String> calls(Entity target) {
        if (!game().getOptions().booleanOption(OptionsConstants.ADVANCED_COMBAT_TAC_OPS_CALLED_SHOTS)) {
            return List.of();
        }
        List<String> calls = new ArrayList<>();
        for (String name : CALLS) {
            CalledShot shot = new CalledShot();
            shot.setCall(CalledShot.CALLED_HIGH + CALLS.indexOf(name));
            if (shot.isValid(target) == null) {
                calls.add(name);
            }
        }
        return calls;
    }

    /** Hexes of the unit's board in the forward arc of its torso facing, within 30 hexes. */
    private List<Position> forwardArc(Entity entity) {
        List<Position> arc = new ArrayList<>();
        Coords from = entity.getPosition();
        Board board = (from == null) ? null : game().getBoard(Math.max(0, entity.getBoardId()));
        if (board == null) {
            return arc;
        }
        for (int y = 0; y < board.getHeight(); y++) {
            for (int x = 0; x < board.getWidth(); x++) {
                Coords c = new Coords(x, y);
                if (!c.equals(from) && (from.distance(c) <= 30)
                      && ComputeArc.isInArc(from, entity.getSecondaryFacing(), c, Compute.ARC_FORWARD)) {
                    arc.add(new Position(x, y));
                }
            }
        }
        return arc;
    }

    private void planPhysical(PlanPhysical request) throws BadRequest {
        Entity attacker = ownUnit(request.unitId());
        Entity target = unit(request.targetId());
        boolean infantry = target.isConventionalInfantry();
        List<PhysicalOption> options = new ArrayList<>();
        List<String> attacks = new ArrayList<>(PHYSICAL_ATTACKS);
        if (!attacker.getClubs().isEmpty()) {
            attacks.add("club");
        }
        for (String attack : attacks) {
            ToHitData toHit;
            int damage;
            switch (attack) {
                case "punch-left", "punch-right" -> {
                    int arm = attack.endsWith("left") ? PunchAttackAction.LEFT : PunchAttackAction.RIGHT;
                    toHit = PunchAttackAction.toHit(game(), attacker.getId(), target, arm, false);
                    damage = PunchAttackAction.getDamageFor(attacker, arm, infantry, false);
                }
                case "kick-left", "kick-right" -> {
                    int leg = attack.endsWith("left") ? KickAttackAction.LEFT : KickAttackAction.RIGHT;
                    toHit = KickAttackAction.toHit(game(), attacker.getId(), target, leg);
                    damage = KickAttackAction.getDamageFor(attacker, leg, infantry);
                }
                case "club" -> {
                    // As PhysicalDisplay: the unit's club, an uncalled blow, no two-handed swing.
                    MiscMounted club = attacker.getClubs().getFirst();
                    toHit = ClubAttackAction.toHit(game(), attacker.getId(), target, club, ToHitData.HIT_NORMAL, false);
                    damage = ClubAttackAction.getDamageFor(attacker, club, infantry, false);
                }
                default -> {
                    toHit = PushAttackAction.toHit(game(), attacker.getId(), target);
                    damage = 0;
                }
            }
            int value = toHit.getValue();
            boolean automatic = (value == TargetRoll.IMPOSSIBLE) || (value == TargetRoll.AUTOMATIC_FAIL)
                  || (value == TargetRoll.AUTOMATIC_SUCCESS);
            options.add(new PhysicalOption(attack, automatic ? null : value, toHit.getValueAsString(),
                  toHit.getDesc(), damage));
        }
        send(new PhysicalPlan("physicalPlan", request.requestId(), attacker.getId(), target.getId(), options));
    }

    /** As the Java client highlights deployment hexes: the board's deployment zone check and prohibited terrain. */
    private void deployOptions(DeployOptions request) throws BadRequest {
        Entity entity = ownUnit(request.unitId());
        int boardId = (entity.getBoardId() >= 0) ? entity.getBoardId() : 0;
        Board board = game().getBoard(boardId);
        List<Position> hexes = new ArrayList<>();
        if (board != null) {
            for (int y = 0; y < board.getHeight(); y++) {
                for (int x = 0; x < board.getWidth(); x++) {
                    Coords c = new Coords(x, y);
                    if (board.isLegalDeployment(c, entity) && !entity.isLocationProhibited(c)) {
                        hexes.add(new Position(x, y));
                    }
                }
            }
        }
        send(new DeployEnvelope("deployEnvelope", request.requestId(), entity.getId(), hexes));
    }

    // -----------------------------------------------------------------------------------------------------------------

    private static String gear(String gear) throws BadRequest {
        String g = (gear == null) ? "walk" : gear;
        if (!List.of("walk", "backwards", "jump").contains(g)) {
            throw new BadRequest("bad-request", "gear must be walk, backwards or jump");
        }
        return g;
    }

    private static MoveStepType stepType(String gear) {
        return "backwards".equals(gear) ? MoveStepType.BACKWARDS : MoveStepType.FORWARDS;
    }

    /** As MovementDisplay.maxMP: jump MP, walk MP backwards, otherwise run (or sprint) MP. */
    private int maxMp(Entity entity, String gear) {
        if ("jump".equals(gear)) {
            return entity.getJumpMP();
        }
        if ("backwards".equals(gear)) {
            return entity.getWalkMP();
        }
        if ((entity instanceof Mek) && !(entity instanceof QuadVee)
              && (entity.getMovementMode() == EntityMovementMode.TRACKED)) {
            return entity.getWalkMP();
        }
        return game().getOptions().booleanOption(OptionsConstants.ADVANCED_GROUND_MOVEMENT_TAC_OPS_SPRINT)
              ? entity.getSprintMP() : entity.getRunMP();
    }

    /** EntityMovementType as the wire spells it: MOVE_WALK -> "walk", MOVE_ILLEGAL -> "illegal". */
    static String moveType(EntityMovementType type) {
        if (type == null) {
            return "none";
        }
        String name = type.name().toLowerCase(Locale.ROOT);
        return name.startsWith("move_") ? name.substring(5) : name;
    }

    /** A request that cannot be turned into an engine call (unknown unit, malformed); {@code code} goes on the wire. */
    static final class BadRequest extends Exception {
        final String code;

        BadRequest(String code, String message) {
            super(message);
            this.code = code;
        }
    }
}
