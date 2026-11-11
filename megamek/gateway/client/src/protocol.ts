// MegaMek spectator client - the wire contract of the gateway's spectator protocol. GPLv3, part of MegaMek.
//
// Hand-written from megamek/gateway/src/megamek/gateway/ViewModel.java (the `state` and `board` frames) and
// Frames.java (hello, error, pong). test/contract.test.ts parses both Java files plus the Java wire-contract test and fails if any field
// set, order or basic type here drifts from them, so a Java-side change cannot slip past `npm run build`.
//
// Coordinates are MegaMek-native and 0-based (the Java client shows x=3,y=11 as hex "0412").

/** Protocol identifier the gateway sends in its hello frame (Frames.PROTOCOL). */
export const PROTOCOL = "mm-spectator/0.10";

/** The `state` schema version this client was written against (ViewModelBuilder.SCHEMA_VERSION). */
export const SCHEMA_VERSION = 2;

// ---------------------------------------------------------------------------------------------------------------
// state frame (ViewModel.State and its nested records)
// ---------------------------------------------------------------------------------------------------------------

/** ViewModel.State. Serialized with NON_NULL, so the nullable fields are simply absent. */
export interface StateFrame {
  type: "state";
  schemaVersion: number;
  /** Monotonic snapshot counter (per gateway process). */
  seq: number;
  gameId: string;
  /** GamePhase enum name, lower case: "lounge", "deployment", "movement", "firing", "end_report", ... */
  phase: string;
  round: number;
  activePlayerId?: number;
  activePlayer?: string;
  /** The `board` frame revision this state belongs to (board frames are sent separately, on connect and on change). */
  boardRevision: number;
  /** Every board of the game, without hexes; ordered by id. */
  boards: BoardSummary[];
  players: PlayerView[];
  units: UnitView[];
  /** The current round's resolved attacks, in report order. */
  attacks: AttackView[];
  /** Present only in the victory phase. */
  victory?: VictoryView;
  /** Previous and current round's reports as plain text lines, at most 150. */
  log: LogEntry[];
  /**
   * 0.8: the engine's turn list for the current phase, in order (played turns stay in it); in report phases, the last
   * turn phase's list. Absent from older gateways.
   */
  turns?: TurnView[];
  /** 0.8: the index in `turns` of the turn being played; absent before the first turn. */
  turnIndex?: number;
  /** 0.8: each team's initiative roll this round, highest (rank 1, the winner) first. */
  initiative?: InitiativeView[];
  /** 0.8: the current round's critical events (crits, ammo explosions, shutdowns, pilot hits, units destroyed). */
  events?: EventView[];
  /**
   * 0.9: the minefields this view knows of — a seat's what the engine told its player (own, team's, revealed enemy
   * ones), the spectator feed's all. Absent when there are none, and from older gateways.
   */
  minefields?: MinefieldView[];
  /**
   * Additive within 0.10 (the Solaris VII play-UI readout): each hit of this round's attacks as the engine reported it
   * — location, damage, and the armor/structure the engine said were left. Absent when there are none, and from
   * older gateways.
   */
  hits?: HitView[];
  /** Additive within 0.10: units at or over the engine's shutdown heat, with its numbers. Absent when none. */
  heatRisks?: HeatRiskView[];
}

/**
 * ViewModel.HitView (additive, 0.10): one location's hit in an attack (`attackIndex` = the attack's `index`). The
 * numbers are the engine's report lines; one it didn't write is null.
 */
export interface HitView {
  round: number;
  attackIndex: number;
  targetId: number | null;
  location: string;
  damage: number;
  internal: boolean;
  armorLeft: number | null;
  internalLeft: number | null;
  armorDestroyed: boolean;
  sectionDestroyed: boolean;
}

/**
 * ViewModel.HeatRiskView (additive, 0.10): a unit at or over the engine's first shutdown heat. `level`: shutdown,
 * ammo or auto; `shutdownAvoid` the engine's Avoid number (null at automatic shutdown).
 */
export interface HeatRiskView {
  unitId: number;
  heat: number;
  level: "shutdown" | "ammo" | "auto";
  shutdownAvoid: number | null;
  firstShutdownHeat: number;
  ammoRiskHeat: number;
  autoShutdownHeat: number;
  shutdown: boolean;
}

/**
 * ViewModel.MinefieldView (0.9). `type`: conventional, command-detonated, vibrabomb, active, emp, inferno, tripwire or
 * pitfall; `density` the damage it does; `ownerId` the player who laid it; `setting` a vibrabomb's (or EMP mine's)
 * weight setting in tons, else null.
 */
export interface MinefieldView {
  pos: Position;
  type: string;
  density: number;
  ownerId: number;
  setting: number | null;
}

/** ViewModel.TurnView (0.8): a turn of the phase; `unitId` when the turn belongs to one unit. */
export interface TurnView {
  playerId: number;
  unitId: number | null;
}

/**
 * ViewModel.InitiativeView (0.8): a team's roll, or one unit's under individual initiative (the Solaris VII bouts).
 * The highest roll wins (rank 1); turns go to the lowest roll first.
 */
export interface InitiativeView {
  teamId: number;
  playerIds: number[];
  /** The unit, for individual initiative; null for a team roll. */
  unitId: number | null;
  /** Dice plus bonus, one per roll (ties add rolls). */
  rolls: number[];
  /** The engine's rendering, e.g. "8[6+2] / 11[9+2]". */
  text: string;
  rank: number;
}

/** ViewModel.Boards: the `board` frame, every map with all hexes. */
export interface BoardFrame {
  type: "board";
  schemaVersion: number;
  gameId: string;
  revision: number;
  boards: BoardView[];
}

export interface BoardSummary {
  id: number;
  name: string;
  width: number;
  height: number;
}

export interface PlayerView {
  id: number;
  name: string;
  team: number;
  /** PlayerColour enum name, lower case ("blue", "red", "spring_green", ...). */
  colour: string;
  bot: boolean;
  observer: boolean;
  /** Nobody is connected for this player: the seat can be taken (by a browser `join`, or a Java client). */
  ghost: boolean;
  /** The player has finished the current phase (MegaMek's Done / ready flag). */
  done: boolean;
}

export interface BoardView {
  id: number;
  name: string;
  width: number;
  height: number;
  hexes: HexView[];
}

export interface HexView {
  x: number;
  y: number;
  /** Hex level (MegaMek Hex.getLevel()). */
  elevation: number;
  /**
   * "<terrain name>:<level>" using MegaMek's internal terrain names, e.g. "woods:1", "water:2", followed by
   * "@<exits>" when the terrain has exits (bit d = connects towards direction d), e.g. "road:1@9".
   */
  terrain: string[];
}

/** ViewModel.UnitView. Serialized with ALWAYS, so nullable fields are present as null. */
export interface UnitView {
  id: number;
  name: string;
  chassis: string;
  model: string;
  /** UnitType name: "Mek", "Tank", "BattleArmor", "Infantry", "ProtoMek", "VTOL", "Naval", ... */
  unitType: string;
  ownerId: number;
  owner: string | null;
  /** null when not on the board (undeployed, or removed from the game). */
  pos: Position | null;
  boardId: number;
  /** 0 = north, clockwise in 60 degree steps. */
  facing: number;
  /** Torso / turret facing, same convention. */
  secondaryFacing: number;
  elevation: number;
  tonnage: number;
  move: Movement;
  armorRemaining: number;
  armorMax: number;
  internalRemaining: number;
  internalMax: number;
  heat: number;
  shutdown: boolean;
  prone: boolean;
  destroyed: boolean;
  doomed: boolean;
  deployed: boolean;
  done: boolean;
  /** Left the game (destroyed, fled, ...): listed after the on-board units, with pos null. */
  removed: boolean;
  pilot: Pilot | null;
  /**
   * URL path of the unit's MegaMek icon on the gateway ("/art/units/..."), or null when unit art is off or the unit
   * has no icon file: draw the glyph token. The art is CC BY-NC-SA 4.0; see HelloFrame.unitArt.
   */
  icon: string | null;
  /**
   * 0.8: armor and internal structure per location, in the engine's location order. Absent from older gateways'
   * frames, so read it as `unit.locations ?? []`.
   */
  locations: LocationView[];
  /** 0.8: the heat the unit sinks per turn; null when it does not track heat. Absent from older gateways. */
  heatCapacity: number | null;
  /** 0.8: heat built up this round so far (movement, declared fire), added in the end phase. */
  heatBuildup: number;
  /** 0.8: lasting critical damage. Absent from older gateways: read `unit.crits ?? []`. */
  crits: CritView[];
  /** 0.8 */
  hullDown: boolean;
}

/** ViewModel.CritView (0.8): lasting critical damage, from the unit's critical slots and status. */
export interface CritView {
  /** engine, gyro, sensors, life-support, cockpit, actuator, weapon (destroyed), jammed, motive, immobile, turret, crew */
  kind: string;
  /** Location abbreviation, or null for a whole-unit effect. */
  location: string | null;
  /** The engine's name for the system or equipment ("Standard Gyro", "Lower Arm", "Medium Laser"). */
  name: string;
  hits: number;
}

/** ViewModel.EventView (0.8): a critical event of the current round, from the engine's reports. */
export interface EventView {
  round: number;
  index: number;
  /** crit, limb, section, ammo, shutdown, startup, pilot-hit, unconscious, conscious, pilot-killed, destroyed, crew, turret, motive */
  kind: string;
  unitId: number | null;
  /** The report line. */
  text: string;
}

/** ViewModel.LocationView (0.8): one location's armor (front, and rear where it has one) and internal structure. */
export interface LocationView {
  /** The engine's abbreviation: "HD", "CT", "LA", ... for 'Meks; "FR", "LS", ... for vehicles. */
  abbr: string;
  name: string;
  armor: number;
  armorMax: number;
  /** null when the location has no rear armor. */
  rear: number | null;
  rearMax: number | null;
  internal: number;
  internalMax: number;
  /** Destroyed, doomed or blown off (its numbers read 0). */
  destroyed: boolean;
}

export interface Position {
  x: number;
  y: number;
}

export interface Movement {
  walk: number;
  run: number;
  jump: number;
}

export interface Pilot {
  name: string;
  gunnery: number;
  piloting: number;
  hits: number;
  unconscious: boolean;
  dead: boolean;
}

/** One resolved attack, read by the gateway from the engine's reports. ALWAYS: nullable fields are sent as null. */
export interface AttackView {
  round: number;
  /** Position in the round's attack sequence. */
  index: number;
  kind: "weapon" | "physical" | string;
  attackerId: number;
  /** null for hex / building targets. */
  targetId: number | null;
  target: string | null;
  weapon: string | null;
  toHit: number | null;
  roll: number | null;
  /** null when the reports don't say (e.g. obscured in double-blind). */
  hit: boolean | null;
  damage: number;
  locations: string[];
}

export interface VictoryView {
  draw: boolean;
  playerId: number | null;
  teamId: number | null;
  winners: string[];
}

export interface LogEntry {
  round: number;
  text: string;
}

// ---------------------------------------------------------------------------------------------------------------
// Other server -> client frames (Frames.java)
// ---------------------------------------------------------------------------------------------------------------

export interface HelloFrame {
  type: "hello";
  protocol: string;
  server: string;
  connectionId: number;
  /** "spectator" (following the omniscient feed) or "none" (spectating is disabled: take a seat to see anything). */
  role: string;
  gameAttached: boolean;
  /** Whether this connection gets the omniscient spectator feed until it takes a seat. */
  spectators: boolean;
  /** Whether players can take seats here. */
  seats: boolean;
  /** Whether taking a seat needs the gateway's seat key. */
  seatKey: boolean;
  /** Whether units carry MegaMek icons (UnitView.icon). The client must then show the art's attribution. */
  unitArt: boolean;
  /** 0.10: this bout's seats open only from their join links (`join` with the link's `token`). */
  seatTokens: boolean;
  /** 0.10: watching needs the bout's watch link (`/ws?watch=<token>`); without it `spectators` is false. */
  watchToken: boolean;
}

/** The connection now plays this player and follows the player's own (server-filtered) feed. */
export interface JoinedFrame {
  type: "joined";
  playerId: number;
  playerName: string;
  /** Resumes the seat after a reload or a dropped connection (`resume`). */
  token: string;
}

export interface LeftFrame {
  type: "left";
  playerId: number;
}

/** 0.7: this connection's player conceded; the opponent's victory is forced and the game ends at its victory phase. */
export interface ConcededFrame {
  type: "conceded";
  playerId: number;
}

/**
 * Known codes: read-only, bad-json, no-state, snapshot-failed, serialization; seats: no-seats, bad-key, no-such-seat,
 * seat-taken, join-failed, already-seated, bad-request, bad-token, not-seated, unknown-request; bout seats (0.10):
 * seat-token-needed, bad-seat-token, princess-seat; concede (0.7): no-game,
 * game-over, no-opponent, concede-failed.
 */
export interface ErrorFrame {
  type: "error";
  code: string;
  message: string;
}

export interface PongFrame {
  type: "pong";
}

export type ServerFrame =
  | HelloFrame
  | BoardFrame
  | StateFrame
  | JoinedFrame
  | LeftFrame
  | ConcededFrame
  | ErrorFrame
  | PongFrame
  | AckFrame
  | MoveEnvelopeFrame
  | MovePlanFrame
  | AttackPlanFrame
  | PhysicalPlanFrame
  | DeployEnvelopeFrame
  | MineAllotmentFrame;

// ---------------------------------------------------------------------------------------------------------------
// Commands (protocol 0.4, Commands.java). Queries ask the engine's client-side code about the seat's game; commands
// become the packets a Java client sends, and the server validates them. Every request may carry a requestId, which
// the reply echoes.
// ---------------------------------------------------------------------------------------------------------------

/** "walk" (forwards: walking or running, sprinting when allowed), "backwards" or "jump". */
export type Gear = "walk" | "backwards" | "jump";

export interface DoneRequest {
  type: "done";
  requestId?: string;
  done?: boolean;
}
export interface MoveOptionsRequest {
  type: "moveOptions";
  requestId?: string;
  unitId: number;
  gear?: Gear;
  deployAt?: Position;
  deployFacing?: number;
  /** 0.8: steps taken one at a time first (the engine's step types, lower case); `to` then extends from their end. */
  steps?: string[];
}
export interface PlanMoveRequest {
  type: "planMove";
  requestId?: string;
  unitId: number;
  to?: Position;
  facing?: number;
  gear?: Gear;
  deployAt?: Position;
  deployFacing?: number;
  /** 0.8: steps taken one at a time first (the engine's step types, lower case); `to` then extends from their end. */
  steps?: string[];
  /** 0.8: "charge" or "dfa" (death from above, jump gear) at `targetId`: the path runs to it and ends with that step. */
  attack?: string;
  targetId?: number;
}
export interface MoveRequest {
  type: "move";
  requestId?: string;
  unitId: number;
  /** Omitted: stand still (ends the unit's movement turn without moving). */
  to?: Position;
  facing?: number;
  gear?: Gear;
  /** Walk-on deployment: the hex an undeployed unit enters on (the path starts with a DEPLOY step). */
  deployAt?: Position;
  deployFacing?: number;
  /** 0.8: steps taken one at a time first (the engine's step types, lower case); `to` then extends from their end. */
  steps?: string[];
  /** 0.8: "charge" or "dfa" (death from above, jump gear) at `targetId`: the path runs to it and ends with that step. */
  attack?: string;
  targetId?: number;
  /** 0.9: spend the turn clearing the minefield of this type where the unit stands (one of `moveEnvelope.clearable`). */
  clearMinefield?: string;
}
export interface PlanAttackRequest {
  type: "planAttack";
  requestId?: string;
  unitId: number;
  targetId: number;
  /** 0.8: as if the torso were twisted to this facing (the Java firing display's preview). */
  twist?: number;
  /** 0.8: as if the arms were flipped. */
  flipArms?: boolean;
  /** 0.8: an aimed shot at this location of the target (an abbreviation from `attackPlan.aimable`). */
  aimAt?: string;
  /** 0.8: a called shot: "high", "low", "left" or "right" (TacOps option; see `attackPlan.calls`). */
  called?: string;
  /**
   * 0.9: weapons already declared at other targets this turn (held until the unit fires). The engine's numbers then
   * carry the secondary-target modifier and pick the primary target as it will when resolving.
   */
  declared?: DeclaredFire[];
}
/** Commands.DeclaredFire (0.9): weapons held at one target until the unit fires (the Java firing display's queue). */
export interface DeclaredFire {
  targetId: number;
  weaponIds: number[];
  aimAt?: string;
  called?: string;
}
export interface FireRequest {
  type: "fire";
  requestId?: string;
  unitId: number;
  targetId?: number;
  /** Empty: declare no attack (ends the unit's firing or physical turn). */
  weaponIds?: number[];
  /** Torso/turret facing to fire from. */
  twist?: number;
  /** 0.8: flip the arms to fire backwards. */
  flipArms?: boolean;
  /** 0.8: an aimed shot at this location (set on each weapon that can aim). */
  aimAt?: string;
  /** 0.8: a called shot for each fired weapon (sent before the attack, as the Java client does). */
  called?: string;
  /** 0.9: weapons held at other targets, fired in the same declaration (forward-arc targets first, as the engine expects). */
  declared?: DeclaredFire[];
}
export interface PlanPhysicalRequest {
  type: "planPhysical";
  requestId?: string;
  unitId: number;
  targetId: number;
}
/** punch-left, punch-right, punch-both, kick-left, kick-right, push. To declare none, send fire with no weapons. */
export type PhysicalAttack = "punch-left" | "punch-right" | "punch-both" | "kick-left" | "kick-right" | "push";
export interface PhysicalRequest {
  type: "physical";
  requestId?: string;
  unitId: number;
  targetId: number;
  attack: PhysicalAttack | string;
}
/** Ends the unit's turn without orders (an empty move / declaration), whatever the turn phase. */
export interface PassRequest {
  type: "pass";
  requestId?: string;
  unitId: number;
}
export interface DeployOptionsRequest {
  type: "deployOptions";
  requestId?: string;
  unitId: number;
}
export interface DeployRequest {
  type: "deploy";
  requestId?: string;
  unitId: number;
  at: Position;
  facing: number;
}

export type CommandRequest =
  | DoneRequest
  | MoveOptionsRequest
  | PlanMoveRequest
  | MoveRequest
  | PlanAttackRequest
  | FireRequest
  | PlanPhysicalRequest
  | PhysicalRequest
  | PassRequest
  | DeployOptionsRequest
  | DeployRequest
  | SetModeRequest
  | SetAmmoRequest
  | MineOptionsRequest
  | LayMinesRequest;

/** 0.9: the seat's minefield allotment for the minefield deployment phase (answered with `mineAllotment`). */
export interface MineOptionsRequest {
  type: "mineOptions";
  requestId?: string;
}

/**
 * 0.9: the seat's turn in the minefield deployment phase — lays these minefields (an empty list lays none), as the Java
 * minefield display's Done. The gateway checks them against what that display allows and refuses the whole order
 * otherwise; the server then places them.
 */
export interface LayMinesRequest {
  type: "layMines";
  requestId?: string;
  minefields: LaidMine[];
}

/** Commands.LaidMine (0.9). */
export interface LaidMine {
  at: Position;
  /** conventional, command-detonated, vibrabomb, active or inferno. */
  type: string;
  /** One of `mineAllotment.densities` (default: the highest). */
  density?: number;
  /** A vibrabomb's weight setting in tons (`minSetting`-`maxSetting`). */
  setting?: number;
  /** A sea mine's depth (0 = the surface). */
  depth?: number;
}

/** 0.8: switch a weapon's mode, by name (one of the weapon's `modes` in an attack plan). */
export interface SetModeRequest {
  type: "setMode";
  requestId?: string;
  unitId: number;
  weaponId: number;
  mode: string;
}

/** 0.8: load a weapon from another ammunition bin (one of the weapon's `ammo` choices). */
export interface SetAmmoRequest {
  type: "setAmmo";
  requestId?: string;
  unitId: number;
  weaponId: number;
  ammoId: number;
}

/** Reply to a command: sent = handed to the engine (whether the engine accepted it shows in the next states). */
export interface AckFrame {
  type: "ack";
  requestId: string | null;
  command: string;
  sent: boolean;
  /** Why it was not sent: no-such-unit, not-your-unit (0.10), bad-request, unsupported, unknown-request, failed. */
  code: string | null;
  message: string | null;
}

export interface MoveEnvelopeFrame {
  type: "moveEnvelope";
  requestId: string | null;
  unitId: number;
  gear: string;
  maxMp: number;
  hexes: ReachableHex[];
  /** 0.8: a jammed autocannon can be cleared this turn (the `unjam_rac` step). */
  canUnjam: boolean;
  /** 0.8: the stance steps the Java client would offer where the path ends (go_prone, get_up, careful_stand, hull_down). */
  stances: string[];
  /** 0.9: minefields the unit could clear where it stands (infantry in a mined hex), with the engine's odds. */
  clearable: MineClearing[];
}

/** Commands.MineClearing (0.9): cleared on a 2d6 roll of `clearOn` or more, set off on `accidentOn` or less. */
export interface MineClearing {
  type: string;
  density: number;
  clearOn: number;
  accidentOn: number;
}

/** Commands.MineAllotment (0.9): what the seat may lay this phase. */
export interface MineAllotmentFrame {
  type: "mineAllotment";
  requestId: string | null;
  /** Only the types with minefields left. */
  mines: MineCount[];
  /** The densities the Java display offers, highest first. */
  densities: number[];
  minSetting: number;
  maxSetting: number;
}

/** Commands.MineCount (0.9). */
export interface MineCount {
  type: string;
  count: number;
}

export interface ReachableHex {
  x: number;
  y: number;
  mp: number;
  /** The engine's movement type for the cheapest path there: "walk", "run", "jump", "sprint", ... */
  moveType: string;
  facing: number;
}

export interface MovePlanFrame {
  type: "movePlan";
  requestId: string | null;
  unitId: number;
  gear: string;
  legal: boolean;
  mpUsed: number;
  moveType: string;
  end: Position | null;
  facing: number;
  steps: PlannedStep[];
  /** 0.8: the most MP the path may use in its gear (MP left = maxMp - mpUsed). */
  maxMp: number;
  /** 0.8: the piloting rolls the path would call for, as the Java client lists them. */
  rolls: string[];
  /** 0.8: the charge / death from above the path ends with (the engine's preview), or null. */
  attack: MoveAttack | null;
}

export interface PlannedStep {
  x: number;
  y: number;
  facing: number;
  /** MoveStepType, lower case: "forwards", "backwards", "turn_left", "turn_right", "start_jump", ... */
  step: string;
  mpUsed: number;
  moveType: string;
  legal: boolean;
}

export interface PhysicalPlanFrame {
  type: "physicalPlan";
  requestId: string | null;
  unitId: number;
  targetId: number;
  options: PhysicalOption[];
}

export interface PhysicalOption {
  attack: string;
  toHit: number | null;
  toHitText: string;
  reason: string;
  damage: number;
}

export interface DeployEnvelopeFrame {
  type: "deployEnvelope";
  requestId: string | null;
  unitId: number;
  hexes: Position[];
}

export interface AttackPlanFrame {
  type: "attackPlan";
  requestId: string | null;
  unitId: number;
  targetId: number;
  range: number;
  weapons: WeaponOption[];
  /** 0.8: the torso facing these numbers are for. */
  secondaryFacing: number;
  /** 0.8: the facings the torso may turn to now (empty when it can't twist). */
  twists: number[];
  canFlipArms: boolean;
  armsFlipped: boolean;
  /** 0.8: hexes in the forward arc from `secondaryFacing`, as the engine's ComputeArc decides. */
  arc: Position[];
  /** 0.8: "none", "immobile" (the target can't move) or "targeting-computer". */
  aimMode: string;
  /** 0.8: the target locations the Java client offers to aim at (empty: no aimed shot). */
  aimable: string[];
  /** 0.8: the aimed location these numbers are for, or null. */
  aimAt: string | null;
  /** 0.8: the called shots allowed against this target (empty when the option is off). */
  calls: string[];
  called: string | null;
  /** 0.9: every target of this turn's declaration (the declared ones and this one), with the engine's role for each. */
  targets: TargetRole[];
}

/**
 * Commands.TargetRole (0.9): `primary` when the engine gives the target no secondary-target modifier; otherwise
 * `modifier` (the rules module's: +1 in the forward arc, +1 core / +2 Total Warfare outside it; null when it can't be a
 * secondary target at all)
 * and the engine's `reason`.
 */
export interface TargetRole {
  targetId: number;
  primary: boolean;
  modifier: number | null;
  reason: string | null;
}

export interface WeaponOption {
  weaponId: number;
  name: string;
  location: string;
  /** The engine's to-hit number; null when impossible or automatic (see toHitText). */
  toHit: number | null;
  toHitText: string;
  reason: string;
  canFire: boolean;
  /** Shots left in the linked ammo; null for weapons that need none. */
  shotsLeft: number | null;
  /** 0.8: the heat firing it adds, as the engine charges it (modes, rate of fire). */
  heat: number;
  /** 0.8: the weapon can make an aimed shot in the plan's aiming mode. */
  aimable: boolean;
  /** 0.8: the modes the weapon can switch between (empty when none) and the current one. */
  modes: string[];
  mode: string | null;
  /** 0.8: the bins the weapon can be loaded from, and the one it is loaded from. */
  ammo: AmmoChoice[];
  ammoId: number | null;
  /** 0.8 */
  jammed: boolean;
}

/** Commands.MoveAttack (0.8): a charge / death from above as the engine previews it. */
export interface MoveAttack {
  kind: string;
  targetId: number;
  /** null when impossible (see toHitText / reason). */
  toHit: number | null;
  toHitText: string;
  reason: string;
  damage: number;
  damageTaken: number;
}

/** Commands.AmmoChoice (0.8): an ammunition bin a weapon can be loaded from. */
export interface AmmoChoice {
  ammoId: number;
  name: string;
  shots: number;
}

// ---------------------------------------------------------------------------------------------------------------
// Client -> server requests. Spectators get error/read-only for anything else.
// ---------------------------------------------------------------------------------------------------------------

export type ClientRequest =
  | { type: "ping" }
  | { type: "resync" }
  /** Take a player's seat, by id or by name; `key` when the gateway has a seat key, `token` (0.10) a bout's join token. */
  | { type: "join"; playerId?: number; player?: string; key?: string; token?: string }
  | { type: "resume"; token: string }
  | { type: "leave" }
  /** 0.7: give up the game; the seat then plays out its turns without orders until the victory phase. */
  | { type: "concede" }
  | CommandRequest;

// ---------------------------------------------------------------------------------------------------------------
// Runtime field descriptors. `satisfies Record<keyof T, ...>` makes the compiler reject a missing or extra key, so
// these always describe exactly the interfaces above; the contract test compares them with the Java records.
//
// Kind syntax: "number" | "string" | "boolean" | "<Record>" | "<kind>[]", suffixed with "?" when the field is
// omitted if null (NON_NULL) or "|null" when it is sent as null.
// ---------------------------------------------------------------------------------------------------------------

type Descriptor<T> = { readonly [K in keyof T]-?: string };

export const RECORDS = {
  State: {
    type: "string",
    schemaVersion: "number",
    seq: "number",
    gameId: "string",
    phase: "string",
    round: "number",
    activePlayerId: "number?",
    activePlayer: "string?",
    boardRevision: "number",
    boards: "BoardSummary[]",
    players: "PlayerView[]",
    units: "UnitView[]",
    attacks: "AttackView[]",
    victory: "VictoryView?",
    log: "LogEntry[]",
    turns: "TurnView[]?",
    turnIndex: "number?",
    initiative: "InitiativeView[]?",
    events: "EventView[]?",
    minefields: "MinefieldView[]?",
    hits: "HitView[]?",
    heatRisks: "HeatRiskView[]?",
  } satisfies Descriptor<StateFrame>,
  HitView: {
    round: "number",
    attackIndex: "number",
    targetId: "number|null",
    location: "string",
    damage: "number",
    internal: "boolean",
    armorLeft: "number|null",
    internalLeft: "number|null",
    armorDestroyed: "boolean",
    sectionDestroyed: "boolean",
  } satisfies Descriptor<HitView>,
  HeatRiskView: {
    unitId: "number",
    heat: "number",
    level: "string",
    shutdownAvoid: "number|null",
    firstShutdownHeat: "number",
    ammoRiskHeat: "number",
    autoShutdownHeat: "number",
    shutdown: "boolean",
  } satisfies Descriptor<HeatRiskView>,
  MinefieldView: { pos: "Position", type: "string", density: "number", ownerId: "number", setting: "number|null" } satisfies Descriptor<MinefieldView>,
  CritView: { kind: "string", location: "string|null", name: "string", hits: "number" } satisfies Descriptor<CritView>,
  EventView: {
    round: "number",
    index: "number",
    kind: "string",
    unitId: "number|null",
    text: "string",
  } satisfies Descriptor<EventView>,
  TurnView: { playerId: "number", unitId: "number|null" } satisfies Descriptor<TurnView>,
  InitiativeView: {
    teamId: "number",
    playerIds: "number[]",
    unitId: "number|null",
    rolls: "number[]",
    text: "string",
    rank: "number",
  } satisfies Descriptor<InitiativeView>,
  Boards: {
    type: "string",
    schemaVersion: "number",
    gameId: "string",
    revision: "number",
    boards: "BoardView[]",
  } satisfies Descriptor<BoardFrame>,
  BoardSummary: { id: "number", name: "string", width: "number", height: "number" } satisfies Descriptor<BoardSummary>,
  PlayerView: {
    id: "number",
    name: "string",
    team: "number",
    colour: "string",
    bot: "boolean",
    observer: "boolean",
    ghost: "boolean",
    done: "boolean",
  } satisfies Descriptor<PlayerView>,
  BoardView: {
    id: "number",
    name: "string",
    width: "number",
    height: "number",
    hexes: "HexView[]",
  } satisfies Descriptor<BoardView>,
  HexView: {
    x: "number",
    y: "number",
    elevation: "number",
    terrain: "string[]",
  } satisfies Descriptor<HexView>,
  UnitView: {
    id: "number",
    name: "string",
    chassis: "string",
    model: "string",
    unitType: "string",
    ownerId: "number",
    owner: "string|null",
    pos: "Position|null",
    boardId: "number",
    facing: "number",
    secondaryFacing: "number",
    elevation: "number",
    tonnage: "number",
    move: "Movement",
    armorRemaining: "number",
    armorMax: "number",
    internalRemaining: "number",
    internalMax: "number",
    heat: "number",
    shutdown: "boolean",
    prone: "boolean",
    destroyed: "boolean",
    doomed: "boolean",
    deployed: "boolean",
    done: "boolean",
    removed: "boolean",
    pilot: "Pilot|null",
    icon: "string|null",
    locations: "LocationView[]",
    heatCapacity: "number|null",
    heatBuildup: "number",
    crits: "CritView[]",
    hullDown: "boolean",
  } satisfies Descriptor<UnitView>,
  LocationView: {
    abbr: "string",
    name: "string",
    armor: "number",
    armorMax: "number",
    rear: "number|null",
    rearMax: "number|null",
    internal: "number",
    internalMax: "number",
    destroyed: "boolean",
  } satisfies Descriptor<LocationView>,
  Position: { x: "number", y: "number" } satisfies Descriptor<Position>,
  Movement: { walk: "number", run: "number", jump: "number" } satisfies Descriptor<Movement>,
  Pilot: {
    name: "string",
    gunnery: "number",
    piloting: "number",
    hits: "number",
    unconscious: "boolean",
    dead: "boolean",
  } satisfies Descriptor<Pilot>,
  AttackView: {
    round: "number",
    index: "number",
    kind: "string",
    attackerId: "number",
    targetId: "number|null",
    target: "string|null",
    weapon: "string|null",
    toHit: "number|null",
    roll: "number|null",
    hit: "boolean|null",
    damage: "number",
    locations: "string[]",
  } satisfies Descriptor<AttackView>,
  VictoryView: {
    draw: "boolean",
    playerId: "number|null",
    teamId: "number|null",
    winners: "string[]",
  } satisfies Descriptor<VictoryView>,
  LogEntry: { round: "number", text: "string" } satisfies Descriptor<LogEntry>,
} as const;

export const FRAMES = {
  hello: {
    type: "string",
    protocol: "string",
    server: "string",
    connectionId: "number",
    role: "string",
    gameAttached: "boolean",
    spectators: "boolean",
    seats: "boolean",
    seatKey: "boolean",
    unitArt: "boolean",
    seatTokens: "boolean",
    watchToken: "boolean",
  } satisfies Descriptor<HelloFrame>,
  joined: { type: "string", playerId: "number", playerName: "string", token: "string" } satisfies Descriptor<JoinedFrame>,
  left: { type: "string", playerId: "number" } satisfies Descriptor<LeftFrame>,
  conceded: { type: "string", playerId: "number" } satisfies Descriptor<ConcededFrame>,
  error: { type: "string", code: "string", message: "string" } satisfies Descriptor<ErrorFrame>,
  pong: { type: "string" } satisfies Descriptor<PongFrame>,
} as const;

/** Commands.java records: requests (browser -> gateway) and replies. Checked by the contract test like RECORDS. */
export const COMMAND_RECORDS = {
  Done: { type: "string", requestId: "string?", done: "boolean?" } satisfies Descriptor<DoneRequest>,
  MoveOptions: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    gear: "string?",
    deployAt: "Position?",
    deployFacing: "number?",
    steps: "string[]?",
  } satisfies Descriptor<MoveOptionsRequest>,
  PlanMove: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    to: "Position?",
    facing: "number?",
    gear: "string?",
    deployAt: "Position?",
    deployFacing: "number?",
    steps: "string[]?",
    attack: "string?",
    targetId: "number?",
  } satisfies Descriptor<PlanMoveRequest>,
  Move: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    to: "Position?",
    facing: "number?",
    gear: "string?",
    deployAt: "Position?",
    deployFacing: "number?",
    steps: "string[]?",
    attack: "string?",
    targetId: "number?",
    clearMinefield: "string?",
  } satisfies Descriptor<MoveRequest>,
  PlanAttack: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    targetId: "number",
    twist: "number?",
    flipArms: "boolean?",
    aimAt: "string?",
    called: "string?",
    declared: "DeclaredFire[]?",
  } satisfies Descriptor<PlanAttackRequest>,
  Fire: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    targetId: "number?",
    weaponIds: "number[]?",
    twist: "number?",
    flipArms: "boolean?",
    aimAt: "string?",
    called: "string?",
    declared: "DeclaredFire[]?",
  } satisfies Descriptor<FireRequest>,
  DeclaredFire: { targetId: "number", weaponIds: "number[]", aimAt: "string?", called: "string?" } satisfies Descriptor<DeclaredFire>,
  PlanPhysical: { type: "string", requestId: "string?", unitId: "number", targetId: "number" } satisfies Descriptor<PlanPhysicalRequest>,
  Physical: {
    type: "string",
    requestId: "string?",
    unitId: "number",
    targetId: "number",
    attack: "string?",
  } satisfies Descriptor<PhysicalRequest>,
  Pass: { type: "string", requestId: "string?", unitId: "number" } satisfies Descriptor<PassRequest>,
  DeployOptions: { type: "string", requestId: "string?", unitId: "number" } satisfies Descriptor<DeployOptionsRequest>,
  Deploy: { type: "string", requestId: "string?", unitId: "number", at: "Position", facing: "number" } satisfies Descriptor<DeployRequest>,
  MineOptions: { type: "string", requestId: "string?" } satisfies Descriptor<MineOptionsRequest>,
  LayMines: { type: "string", requestId: "string?", minefields: "LaidMine[]" } satisfies Descriptor<LayMinesRequest>,
  LaidMine: { at: "Position", type: "string", density: "number?", setting: "number?", depth: "number?" } satisfies Descriptor<LaidMine>,
  SetMode: { type: "string", requestId: "string?", unitId: "number", weaponId: "number", mode: "string" } satisfies Descriptor<SetModeRequest>,
  SetAmmo: { type: "string", requestId: "string?", unitId: "number", weaponId: "number", ammoId: "number" } satisfies Descriptor<SetAmmoRequest>,
  AmmoChoice: { ammoId: "number", name: "string", shots: "number" } satisfies Descriptor<AmmoChoice>,
  MoveAttack: {
    kind: "string",
    targetId: "number",
    toHit: "number|null",
    toHitText: "string",
    reason: "string",
    damage: "number",
    damageTaken: "number",
  } satisfies Descriptor<MoveAttack>,
  Ack: {
    type: "string",
    requestId: "string|null",
    command: "string",
    sent: "boolean",
    code: "string|null",
    message: "string|null",
  } satisfies Descriptor<AckFrame>,
  MoveEnvelope: {
    type: "string",
    requestId: "string|null",
    unitId: "number",
    gear: "string",
    maxMp: "number",
    hexes: "ReachableHex[]",
    canUnjam: "boolean",
    stances: "string[]",
    clearable: "MineClearing[]",
  } satisfies Descriptor<MoveEnvelopeFrame>,
  MineClearing: { type: "string", density: "number", clearOn: "number", accidentOn: "number" } satisfies Descriptor<MineClearing>,
  ReachableHex: { x: "number", y: "number", mp: "number", moveType: "string", facing: "number" } satisfies Descriptor<ReachableHex>,
  MovePlan: {
    type: "string",
    requestId: "string|null",
    unitId: "number",
    gear: "string",
    legal: "boolean",
    mpUsed: "number",
    moveType: "string",
    end: "Position|null",
    facing: "number",
    steps: "PlannedStep[]",
    maxMp: "number",
    rolls: "string[]",
    attack: "MoveAttack|null",
  } satisfies Descriptor<MovePlanFrame>,
  PlannedStep: {
    x: "number",
    y: "number",
    facing: "number",
    step: "string",
    mpUsed: "number",
    moveType: "string",
    legal: "boolean",
  } satisfies Descriptor<PlannedStep>,
  AttackPlan: {
    type: "string",
    requestId: "string|null",
    unitId: "number",
    targetId: "number",
    range: "number",
    weapons: "WeaponOption[]",
    secondaryFacing: "number",
    twists: "number[]",
    canFlipArms: "boolean",
    armsFlipped: "boolean",
    arc: "Position[]",
    aimMode: "string",
    aimable: "string[]",
    aimAt: "string|null",
    calls: "string[]",
    called: "string|null",
    targets: "TargetRole[]",
  } satisfies Descriptor<AttackPlanFrame>,
  TargetRole: { targetId: "number", primary: "boolean", modifier: "number|null", reason: "string|null" } satisfies Descriptor<TargetRole>,
  PhysicalPlan: {
    type: "string",
    requestId: "string|null",
    unitId: "number",
    targetId: "number",
    options: "PhysicalOption[]",
  } satisfies Descriptor<PhysicalPlanFrame>,
  PhysicalOption: {
    attack: "string",
    toHit: "number|null",
    toHitText: "string",
    reason: "string",
    damage: "number",
  } satisfies Descriptor<PhysicalOption>,
  DeployEnvelope: { type: "string", requestId: "string|null", unitId: "number", hexes: "Position[]" } satisfies Descriptor<DeployEnvelopeFrame>,
  MineAllotment: {
    type: "string",
    requestId: "string|null",
    mines: "MineCount[]",
    densities: "number[]",
    minSetting: "number",
    maxSetting: "number",
  } satisfies Descriptor<MineAllotmentFrame>,
  MineCount: { type: "string", count: "number" } satisfies Descriptor<MineCount>,
  WeaponOption: {
    weaponId: "number",
    name: "string",
    location: "string",
    toHit: "number|null",
    toHitText: "string",
    reason: "string",
    canFire: "boolean",
    shotsLeft: "number|null",
    heat: "number",
    aimable: "boolean",
    modes: "string[]",
    mode: "string|null",
    ammo: "AmmoChoice[]",
    ammoId: "number|null",
    jammed: "boolean",
  } satisfies Descriptor<WeaponOption>,
} as const;

export type RecordName = keyof typeof RECORDS | keyof typeof COMMAND_RECORDS;
const ALL_RECORDS: Record<string, Record<string, string>> = { ...RECORDS, ...COMMAND_RECORDS };

interface ParsedKind {
  base: string;
  array: boolean;
  optional: boolean;
  nullable: boolean;
}

export function parseKind(kind: string): ParsedKind {
  let k = kind;
  const optional = k.endsWith("?");
  if (optional) k = k.slice(0, -1);
  const nullable = k.endsWith("|null");
  if (nullable) k = k.slice(0, -"|null".length);
  const array = k.endsWith("[]");
  if (array) k = k.slice(0, -2);
  return { base: k, array, optional, nullable };
}

/**
 * Structural check of a value against a record descriptor. Returns human-readable problems (empty = valid). Used by
 * the contract test on the captured sample frame and, in dev builds, on every live frame to spot wire drift early.
 * Unknown extra fields are reported too, since they mean the Java side grew a field this client doesn't know.
 */
export function validate(value: unknown, record: RecordName, path: string = record, out: string[] = []): string[] {
  if (typeof value !== "object" || value === null || Array.isArray(value)) {
    out.push(`${path}: expected object`);
    return out;
  }
  const obj = value as Record<string, unknown>;
  const fields: Record<string, string> = ALL_RECORDS[record]!;
  for (const key of Object.keys(obj)) {
    if (!(key in fields)) out.push(`${path}.${key}: unexpected field`);
  }
  for (const [key, kind] of Object.entries(fields)) {
    const k = parseKind(kind);
    const v = obj[key];
    const at = `${path}.${key}`;
    if (v === undefined) {
      if (!k.optional) out.push(`${at}: missing`);
      continue;
    }
    if (v === null) {
      if (!k.nullable) out.push(`${at}: unexpected null`);
      continue;
    }
    if (k.array) {
      if (!Array.isArray(v)) {
        out.push(`${at}: expected array`);
        continue;
      }
      // Checking every element of a 272-hex board is cheap enough, but cap pathological arrays.
      v.slice(0, 2000).forEach((item, i) => checkScalar(item, k.base, `${at}[${i}]`, out));
    } else {
      checkScalar(v, k.base, at, out);
    }
  }
  return out;
}

function checkScalar(v: unknown, base: string, at: string, out: string[]): void {
  if (base === "number" || base === "string" || base === "boolean") {
    if (typeof v !== base) out.push(`${at}: expected ${base}, got ${typeof v}`);
  } else if (base in ALL_RECORDS) {
    validate(v, base as RecordName, at, out);
  } else {
    out.push(`${at}: unknown kind ${base}`);
  }
}

/** Parses one WebSocket text message. Throws on non-JSON or a frame without a string `type`. */
export function parseFrame(text: string): ServerFrame {
  const value: unknown = JSON.parse(text);
  if (typeof value !== "object" || value === null || typeof (value as { type?: unknown }).type !== "string") {
    throw new Error("frame without a type");
  }
  return value as ServerFrame;
}
