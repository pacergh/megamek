// MegaMek web client - giving orders as a seated player: the Orders panel and the board interaction behind it.
// GPLv3, part of MegaMek.
//
//   movement   select a unit -> envelope (engine path finder) -> hover/click a hex -> planned path (engine) ->
//              rotate the final facing -> Move; or Stand still. Undeployed units first pick a deployment hex
//              (walk-on: the path starts with the engine's DEPLOY step).
//   firing     select a unit -> click an enemy -> per-weapon to-hit (engine) -> tick weapons -> Fire; or No attack.
//              Splitting fire (0.9): T holds the ticked weapons for this target, click another enemy; the engine's
//              numbers then count the held attacks (secondary-target modifier) and Fire sends them all.
//   physical   select a unit -> click an adjacent enemy -> punch/kick/push options (engine) -> Attack; or No attack.
//   deployment select an undeployed unit -> pick a legal hex -> rotate -> Deploy.
//   minefields (0.9) the minefield deployment phase: pick a type and density -> click hexes -> Lay (one packet, as the
//              Java display's Done). In movement, infantry in a mined hex can spend the turn clearing it.
//   other turn phases: Pass. Report phases: Done.
//
// Orders go to the server through the gateway; the server validates them. If the server does not accept an order
// (still our turn, unit not done a few seconds later), the panel says so.
import { playerColour } from "../colours";
import { h, replace } from "../dom";
import { hexLabel } from "../hex";
import { mineName } from "../mineLayer";
import type {
  AttackPlanFrame,
  CommandRequest,
  DeclaredFire,
  LaidMine,
  MineAllotmentFrame,
  MineClearing,
  DeployEnvelopeFrame,
  Gear,
  MoveEnvelopeFrame,
  MovePlanFrame,
  PhysicalPlanFrame,
  Position,
  StateFrame,
  UnitView,
} from "../protocol";
import { heatGauge } from "../readout/heat";
import { locationReadout } from "../readout/locations";
import { FACING_NAMES } from "../units";
import { ACTING_MODES, facingTowards, ordersFor, rotate, type OrderMode, type Orders, type PlanStep } from "./orders";
import type { OverlayLayer } from "./overlayLayer";
import { Latest, RequestError, type ReplyFrame, type Requests } from "./requests";

const REJECTION_CHECK_MS = 4000;

export interface ControllerHost {
  requests: Requests;
  overlay: OverlayLayer;
  /** Selects a unit in the rest of the UI (detail panel, token ring). */
  select(id: number | null): void;
  toast(text: string): void;
  /** The orders or the plan changed (the guidance strip and the Done button follow). */
  changed?(): void;
}

/** Weapons held at a target until the unit fires (0.9), and what the plan said about them when they were held. */
interface Held {
  targetId: number;
  weaponIds: number[];
  aimAt: string | null;
  called: string | null;
  heat: number;
}

interface Pending {
  unitId: number;
  phase: string;
  round: number;
  timer: ReturnType<typeof setTimeout>;
}

export class PlayController {
  readonly section: HTMLElement;
  private readonly body = h("div", { class: "orders-body" });
  private readonly headline = h("div", { class: "orders-headline" });
  private state: StateFrame | null = null;
  private playerId: number | null = null;
  private orders: Orders = { mode: "spectating", headline: "", actors: [] };
  private turnKey = "";
  private actor: number | null = null;
  private gear: Gear = "walk";
  private envelope: MoveEnvelopeFrame | null = null;
  private deployAt: Position | null = null;
  private deployFacing = 0;
  private destination: Position | null = null;
  /** Steps taken one at a time (0.8): the engine's step types; a clicked hex extends the path from their end. */
  private steps: string[] = [];
  /** A charge or death from above being planned (0.8), and its target. */
  private melee: "charge" | "dfa" | null = null;
  private meleeTarget: UnitView | null = null;
  private facing: number | null = null;
  private plan: MovePlanFrame | null = null;
  private attackPlan: AttackPlanFrame | null = null;
  private physicalPlan: PhysicalPlanFrame | null = null;
  private chosenWeapons = new Set<number>();
  private chosenPhysical: string | null = null;
  /** Firing (0.8): the torso facing chosen for the shots (null = as it is), or arms flipped instead. */
  private twist: number | null = null;
  private flipArms = false;
  private targetUnit: UnitView | null = null;
  /** Firing (0.8): an aimed shot at a target location, or a called shot — one or the other, as the engine allows. */
  private aimAt: string | null = null;
  private called: string | null = null;
  /** Firing (0.9): weapons held at earlier targets this turn; they fire with the current target's in one declaration. */
  private held: Held[] = [];
  /** Minefield deployment (0.9): the seat's allotment, the type, density and setting to lay next, what is placed. */
  private allotment: MineAllotmentFrame | null = null;
  private mineType: string | null = null;
  private mineDensity = 30;
  private mineSetting = 50;
  private planted: LaidMine[] = [];
  /** Movement (0.9): the minefield the unit would clear where it stands, waiting for the go-ahead. */
  private clearing: MineClearing | null = null;
  private busy = false;
  private pending: Pending | null = null;
  private readonly hoverPlans = new Latest();

  constructor(private readonly host: ControllerHost) {
    this.section = h("section", { class: "panel orders", hidden: true }, h("h2", {}, "Orders"), this.headline, this.body);
  }

  get mode(): OrderMode {
    return this.orders.mode;
  }

  /** How far the current order has got (which unit, hex, target): read by the guidance strip and the Done button. */
  get step(): PlanStep {
    const mode = this.orders.mode;
    if (!ACTING_MODES.has(mode)) return "none";
    if (this.busy) return "sending";
    if (mode === "pass") return this.orders.actors.length ? "pass" : "no-actors";
    if (mode === "minefields") return this.planted.length ? "mines-placed" : "mine-pick";
    const unit = this.unit(this.actor);
    if (!unit) return this.orders.actors.length ? "pick-unit" : "no-actors";
    if (mode === "deployment") return this.deployAt ? "placed" : "pick-hex";
    if (mode === "movement") {
      if (!unit.deployed && !this.deployAt) return "pick-entry";
      if (this.clearing) return "clear-mine";
      if (this.melee) {
        if (!this.meleeTarget) return "melee-target";
        if (!this.plan) return "planning";
        return this.plan.legal && this.plan.attack?.toHit != null ? "melee-planned" : "melee-illegal";
      }
      if (!this.destination && this.steps.length) return !this.plan ? "planning" : this.plan.legal ? "stepped" : "stepped-illegal";
      if (!this.destination) return unit.deployed ? "pick-destination" : "entry-placed";
      return !this.plan ? "planning" : this.plan.legal ? "planned" : "planned-illegal";
    }
    if (mode === "firing" && this.held.length && !(this.attackPlan && this.chosenWeapons.size)) return "held";
    if (!(mode === "firing" ? this.attackPlan : this.physicalPlan)) return "pick-target";
    return (mode === "firing" ? this.chosenWeapons.size > 0 : this.chosenPhysical !== null) ? "aim" : "aim-none";
  }

  /** The unit being given orders, if any. */
  get actorUnit(): UnitView | null {
    return this.unit(this.actor) ?? null;
  }

  /** Weapons that Fire would declare: ticked in the firing table plus those held at other targets (Done's label). */
  get chosenCount(): number {
    if (this.orders.mode === "minefields") return this.planted.length;
    if (this.orders.mode !== "firing") return this.chosenPhysical ? 1 : 0;
    return (this.attackPlan ? this.chosenWeapons.size : 0) + this.held.reduce((n, h) => n + h.weaponIds.length, 0);
  }

  /** The targets whose weapons are held (0.9), in the order they were held. */
  get heldTargets(): readonly number[] {
    return this.held.map((h) => h.targetId);
  }

  /** Esc / Undo has a plan to drop (nothing has been sent for it yet). */
  get canUndo(): boolean {
    return Boolean(
      this.destination || this.steps.length || this.melee || this.attackPlan || this.physicalPlan || this.deployAt || this.held.length || this.planted.length || this.clearing,
    );
  }

  /** The seat changed (joined, left, resumed). */
  setSeat(playerId: number | null): void {
    this.playerId = playerId;
    this.turnKey = "";
    this.reset();
    this.section.hidden = playerId === null;
    if (this.state) this.update(this.state);
  }

  update(state: StateFrame): void {
    this.state = state;
    this.orders = ordersFor(state, this.playerId);
    const key = `${state.gameId}|${state.round}|${state.phase}|${state.activePlayerId ?? ""}|${this.orders.mode}`;
    if (key !== this.turnKey) {
      this.turnKey = key;
      this.reset();
      // One unit to give orders to: select it straight away.
      if (this.orders.actors.length === 1) void this.selectActor(this.orders.actors[0]!);
      // The minefield phase: ask what this player may lay.
      if (this.orders.mode === "minefields") void this.loadAllotment();
    } else if (this.actor !== null && !this.orders.actors.includes(this.actor)) {
      // The unit finished its turn (or the server took it away): start over.
      this.reset();
    }
    this.checkPending(state);
    this.render();
  }

  private reset(): void {
    this.actor = null;
    this.gear = "walk";
    this.envelope = null;
    this.deployAt = null;
    this.destination = null;
    this.steps = [];
    this.melee = null;
    this.meleeTarget = null;
    this.facing = null;
    this.plan = null;
    this.attackPlan = null;
    this.physicalPlan = null;
    this.chosenWeapons.clear();
    this.chosenPhysical = null;
    this.twist = null;
    this.flipArms = false;
    this.targetUnit = null;
    this.aimAt = null;
    this.called = null;
    this.held = [];
    this.allotment = null;
    this.mineType = null;
    this.planted = [];
    this.clearing = null;
    this.hoverPlans.reset();
    this.host.overlay.clear();
  }

  private unit(id: number | null): UnitView | undefined {
    return id === null ? undefined : this.state?.units.find((u) => u.id === id);
  }

  private request<T extends ReplyFrame>(request: CommandRequest): Promise<T | null> {
    return this.host.requests.request<T>(request).catch((e: unknown) => {
      this.host.toast(e instanceof RequestError ? `Order failed: ${e.message}` : String(e));
      return null;
    });
  }

  // -------------------------------------------------------------------------------------------------------------
  // Board input
  // -------------------------------------------------------------------------------------------------------------

  /** A click on the board; returns true when the orders UI used it. */
  click(hex: Position | null, unitsThere: readonly UnitView[]): boolean {
    const mode = this.orders.mode;
    if (!ACTING_MODES.has(mode) || !hex) return false;
    if (mode === "minefields") return this.mineClick(hex);
    const mineThere = unitsThere.find((u) => this.orders.actors.includes(u.id));
    const enemyThere = unitsThere.find((u) => u.ownerId !== this.playerId && !u.destroyed && !u.removed);
    if (mineThere && mineThere.id !== this.actor && !(mode === "movement" && this.actor !== null && this.envelope)) {
      void this.selectActor(mineThere.id);
      return true;
    }
    if (this.actor === null) return false;
    if (mode === "movement" && this.melee) {
      if (enemyThere) void this.planMelee(enemyThere);
      else this.host.toast("Click an enemy unit to charge or jump onto.");
      return true;
    }
    if (mode === "movement") return this.movementClick(hex, mineThere);
    if (mode === "deployment") return this.deploymentClick(hex);
    if ((mode === "firing" || mode === "physical") && enemyThere) {
      void this.target(enemyThere);
      return true;
    }
    return false;
  }

  hover(hex: Position | null): void {
    if (this.orders.mode !== "movement" || this.actor === null || this.destination !== null || !hex) return;
    // Stepping: the plan on show is the steps; a click (not a hover) adds a leg from their end. Charging: a target.
    if (this.steps.length || this.melee) return;
    if (this.unit(this.actor)?.pos === null && !this.deployAt) return;
    const reachable = this.host.overlay.envelopeAt(hex.x, hex.y);
    if (!reachable) {
      if (this.plan) {
        this.plan = null;
        this.host.overlay.setPlan(null);
      }
      return;
    }
    if (this.plan?.end?.x === hex.x && this.plan.end.y === hex.y) return;
    void this.planTo(hex, null, true);
  }

  /** R / Shift+R: turn the planned final facing (or the deployment facing). */
  rotate(by: number): void {
    if (this.orders.mode === "movement" && this.destination) {
      const base = this.facing ?? this.plan?.facing ?? 0;
      this.facing = rotate(base, by);
      void this.planTo(this.destination, this.facing, false);
    } else if (this.orders.mode === "movement" && this.actor !== null && (this.steps.length || this.unit(this.actor)?.deployed)) {
      // No hex planned: turning is a step of its own (turn in place, or between steps).
      this.addStep(by > 0 ? "turn_right" : "turn_left");
    } else if (this.deployAt) {
      this.deployFacing = rotate(this.deployFacing, by);
      if (this.orders.mode === "movement") void this.loadEnvelope();
      this.render();
    }
  }

  /** Enter: carry out the planned order (a walk-on unit with only an entry hex enters there and stops). */
  confirm(): void {
    // A hover preview is not a plan: only a clicked destination moves (else Enter would send "stand still").
    if (this.orders.mode === "movement" && this.clearing) {
      void this.clearMine();
    } else if (this.orders.mode === "minefields") {
      if (this.planted.length) void this.layMines(this.planted);
    } else if (this.orders.mode === "movement" && this.melee) {
      if (this.plan?.legal && this.plan.attack?.toHit != null) void this.move();
    } else if (this.orders.mode === "movement" && this.destination && this.plan?.legal) void this.move();
    else if (this.orders.mode === "movement" && !this.destination && this.steps.length && this.plan?.legal) void this.move();
    else if (this.orders.mode === "movement" && this.deployAt && !this.destination && !this.steps.length) void this.move();
    else if (this.orders.mode === "firing" && ((this.attackPlan && this.chosenWeapons.size) || this.held.length)) void this.fire();
    else if (this.orders.mode === "physical" && this.physicalPlan && this.chosenPhysical) void this.physical();
    else if (this.orders.mode === "deployment" && this.deployAt) void this.deploy();
    else if (this.orders.mode === "pass") void this.pass();
    else if (this.orders.mode === "acknowledge") void this.done();
  }

  /**
   * T / + Target (0.9 gateways): hold the ticked weapons for this target and pick another, as the Java firing display
   * queues each declared attack. The next target's numbers count the held attacks (the engine's secondary-target
   * modifier); Fire sends them all.
   */
  holdTarget(): void {
    const plan = this.attackPlan;
    // Only a 0.9 gateway takes held attacks (its plans carry each target's role).
    if (this.orders.mode !== "firing" || !plan || plan.targets === undefined || !this.chosenWeapons.size || this.busy) return;
    const heat = plan.weapons.filter((w) => this.chosenWeapons.has(w.weaponId)).reduce((sum, w) => sum + (w.heat ?? 0), 0);
    this.held = [...this.held, { targetId: plan.targetId, weaponIds: [...this.chosenWeapons], aimAt: this.aimAt, called: this.called, heat }];
    this.dropTarget();
    this.showHeld();
    this.render();
  }

  /** Drops the current target's plan (its numbers, ticks, aim and call), keeping the held ones. */
  private dropTarget(): void {
    this.attackPlan = null;
    this.targetUnit = null;
    this.chosenWeapons.clear();
    this.aimAt = null;
    this.called = null;
    this.host.overlay.setTarget(null);
  }

  /** Rings the held targets on the board. */
  private showHeld(): void {
    this.host.overlay.setHeld(this.held.map((h) => this.unit(h.targetId)?.pos).filter((p): p is Position => !!p));
  }

  private declared(): DeclaredFire[] {
    return this.held.map((h) => ({
      targetId: h.targetId,
      weaponIds: h.weaponIds,
      ...(h.aimAt !== null ? { aimAt: h.aimAt } : {}),
      ...(h.called !== null ? { called: h.called } : {}),
    }));
  }

  // -------------------------------------------------------------------------------------------------------------
  // Minefields (0.9)
  // -------------------------------------------------------------------------------------------------------------

  private async loadAllotment(): Promise<void> {
    const key = this.turnKey;
    const reply = await this.request<MineAllotmentFrame>({ type: "mineOptions" });
    if (!reply || reply.type !== "mineAllotment" || this.turnKey !== key) return;
    this.allotment = reply;
    this.mineType = reply.mines.find((m) => m.count > 0)?.type ?? null;
    this.mineDensity = reply.densities[0] ?? 30;
    this.mineSetting = Math.min(Math.max(this.mineSetting, reply.minSetting), reply.maxSetting);
    this.render();
  }

  /** Minefields of a type still to place: the allotment less those placed. */
  minesLeft(type: string): number {
    const count = this.allotment?.mines.find((m) => m.type === type)?.count ?? 0;
    return count - this.planted.filter((m) => m.type === type).length;
  }

  /** The minefields placed and not yet sent (0.9), in the order placed. */
  get plantedMines(): readonly LaidMine[] {
    return this.planted;
  }

  /** The type (and density, setting) the next click lays. */
  setMineType(type: string): void {
    this.mineType = type;
    this.render();
  }

  private mineClick(hex: Position): boolean {
    if (!this.allotment || this.busy) return true;
    const type = this.mineType;
    // Clicking a hex that has one of this type placed takes it back.
    const again = this.planted.findIndex((m) => m.at.x === hex.x && m.at.y === hex.y && m.type === type);
    if (again >= 0) {
      this.planted = this.planted.filter((_, i) => i !== again);
    } else if (!type) {
      this.host.toast("Choose a minefield type in Orders first.");
      return true;
    } else if (this.minesLeft(type) <= 0) {
      this.host.toast(`No ${mineName(type).toLowerCase()} minefields left to place.`);
      return true;
    } else {
      this.planted = [...this.planted, { at: hex, type, density: this.mineDensity, ...(type === "vibrabomb" ? { setting: this.mineSetting } : {}) }];
      if (this.minesLeft(type) <= 0) this.mineType = this.allotment.mines.find((m) => this.minesLeft(m.type) > 0)?.type ?? type;
    }
    this.showPlanted();
    this.render();
    return true;
  }

  private showPlanted(): void {
    this.host.overlay.setPlannedMines(this.planted);
  }

  /** Lays these minefields (none: skip), as the Java minefield display's Done. The gateway refuses what it wouldn't. */
  private layMines(minefields: readonly LaidMine[]): Promise<void> {
    return this.send({ type: "layMines", minefields: [...minefields] }, null);
  }

  /** A minefield the unit could clear where it stands (0.9 envelopes list them): the odds first, Enter goes ahead. */
  startClear(clearing: MineClearing | null): void {
    if (this.orders.mode !== "movement" || this.actor === null) return;
    this.clearing = clearing;
    this.destination = null;
    this.steps = [];
    this.melee = null;
    this.facing = null;
    this.plan = null;
    this.host.overlay.setPlan(null);
    this.render();
  }

  /** As the Java client's Clear button: the unit spends its movement clearing the minefield (the engine's step). */
  private clearMine(): Promise<void> {
    const id = this.actor;
    const clearing = this.clearing;
    if (id === null || !clearing) return Promise.resolve();
    return this.send({ type: "move", unitId: id, clearMinefield: clearing.type }, id);
  }

  /** Charge / DFA (0.8 gateways): the next enemy clicked is the target; the engine plans the path and the odds. */
  startMelee(kind: "charge" | "dfa" | null): void {
    if (this.orders.mode !== "movement" || this.actor === null) return;
    this.melee = this.melee === kind ? null : kind;
    this.meleeTarget = null;
    this.destination = null;
    this.facing = null;
    this.plan = null;
    this.host.overlay.setPlan(null);
    this.render();
  }

  private async planMelee(enemy: UnitView): Promise<void> {
    const id = this.actor;
    const kind = this.melee;
    if (id === null || !kind || !enemy.pos) return;
    this.meleeTarget = enemy;
    this.plan = null;
    this.host.overlay.setTarget(enemy.pos);
    this.render();
    const plan = await this.request<MovePlanFrame>({
      type: "planMove",
      unitId: id,
      gear: kind === "dfa" ? "jump" : this.gear,
      attack: kind,
      targetId: enemy.id,
      ...(this.steps.length ? { steps: this.steps } : {}),
      ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
    });
    if (!plan || plan.type !== "movePlan" || this.actor !== id || this.melee !== kind) return;
    this.plan = plan;
    this.host.overlay.setPlan(plan);
    this.render();
  }

  /** W / S (and the step buttons; R / Shift+R with no hex planned): one more step on the path (0.8 gateways). */
  addStep(step: string): void {
    if (this.orders.mode !== "movement" || this.actor === null || this.busy) return;
    const unit = this.unit(this.actor);
    if (!unit || (!unit.deployed && !this.deployAt)) return;
    // A clicked leg becomes part of the path first: "walk there, then turn and step on".
    if (this.destination) {
      const end = this.plan?.end;
      if (this.plan?.legal && end?.x === this.destination.x && end.y === this.destination.y) this.steps = stepTypes(this.plan);
      this.destination = null;
      this.facing = null;
    }
    this.steps = [...this.steps, step];
    void this.planSteps();
  }

  /**
   * A stance step (0.8 gateways): go prone, stand up, careful stand, hull down. Standing up starts the path afresh
   * unless it follows a hull-down step, as the Java client's Get Up button does.
   */
  stance(step: string): void {
    if ((step === "get_up" || step === "careful_stand") && !this.steps.includes("hull_down")) {
      this.steps = [];
      this.destination = null;
      this.facing = null;
    }
    this.addStep(step);
  }

  /** Backspace: drop the clicked leg, or else the last step. True when there was something to take back. */
  undoStep(): boolean {
    if (this.orders.mode !== "movement") return false;
    if (this.destination) {
      this.destination = null;
      this.facing = null;
    } else if (this.steps.length) {
      this.steps = this.steps.slice(0, -1);
    } else {
      return false;
    }
    if (this.steps.length) {
      void this.planSteps();
    } else {
      this.plan = null;
      this.host.overlay.setPlan(null);
      void this.loadEnvelope();
      this.render();
    }
    return true;
  }

  /** Esc: drop the current plan (keep the unit selected). Splitting fire, it takes back one target at a time. */
  cancel(): boolean {
    if (this.orders.mode === "minefields") {
      if (!this.planted.length) return false;
      this.planted = this.planted.slice(0, -1);
      this.showPlanted();
      this.render();
      return true;
    }
    if (this.orders.mode === "firing" && this.held.length) {
      if (this.attackPlan || this.targetUnit) this.dropTarget();
      else this.held = this.held.slice(0, -1);
      this.showHeld();
      if (!this.held.length) this.host.overlay.setArc([]);
      this.render();
      return true;
    }
    if (this.canUndo) {
      const actor = this.actor;
      this.reset();
      if (actor !== null) void this.selectActor(actor);
      return true;
    }
    return false;
  }

  // -------------------------------------------------------------------------------------------------------------
  // Queries
  // -------------------------------------------------------------------------------------------------------------

  private async selectActor(id: number): Promise<void> {
    this.reset();
    this.actor = id;
    this.host.select(id);
    const unit = this.unit(id);
    const mode = this.orders.mode;
    if (!unit) return;
    if (mode === "deployment" || (mode === "movement" && !unit.deployed)) {
      const env = await this.request<DeployEnvelopeFrame>({ type: "deployOptions", unitId: id });
      if (env && env.type === "deployEnvelope" && this.actor === id) this.host.overlay.setDeployHexes(env.hexes);
    } else if (mode === "movement") {
      await this.loadEnvelope();
    }
    this.render();
  }

  private async loadEnvelope(): Promise<void> {
    const id = this.actor;
    if (id === null) return;
    const request: CommandRequest = {
      type: "moveOptions",
      unitId: id,
      gear: this.gear,
      ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
      ...(this.steps.length ? { steps: this.steps } : {}),
    };
    const env = await this.request<MoveEnvelopeFrame | ReplyFrame>(request);
    if (!env || this.actor !== id) return;
    if (env.type === "ack") {
      this.host.toast(`No movement envelope: ${env.message ?? env.code}`);
      return;
    }
    if (env.type !== "moveEnvelope") return;
    this.envelope = env;
    this.host.overlay.setEnvelope(env.hexes);
    this.render();
  }

  /** The engine's plan for the steps so far, and the envelope from where they end. */
  private async planSteps(): Promise<void> {
    const id = this.actor;
    if (id === null) return;
    this.plan = null;
    this.render();
    const request: CommandRequest = {
      type: "planMove",
      unitId: id,
      gear: this.gear,
      steps: this.steps,
      ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
    };
    const plan = await this.hoverPlans.run(() => this.request<MovePlanFrame>(request));
    if (!plan || plan.type !== "movePlan" || this.actor !== id || this.destination) return;
    this.plan = plan;
    this.host.overlay.setPlan(plan);
    this.render();
    await this.loadEnvelope();
  }

  private async planTo(hex: Position, facing: number | null, preview: boolean): Promise<void> {
    const id = this.actor;
    if (id === null) return;
    const request: CommandRequest = {
      type: "planMove",
      unitId: id,
      to: hex,
      gear: this.gear,
      ...(facing !== null ? { facing } : {}),
      ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
      ...(this.steps.length ? { steps: this.steps } : {}),
    };
    const plan = await this.hoverPlans.run(() => this.request<MovePlanFrame>(request));
    if (!plan || plan.type !== "movePlan" || this.actor !== id) return;
    if (preview && this.destination) return;
    this.plan = plan;
    this.host.overlay.setPlan(plan);
    this.render();
  }

  private async target(enemy: UnitView): Promise<void> {
    const id = this.actor;
    if (id === null || !enemy.pos) return;
    this.host.overlay.setTarget(enemy.pos);
    if (this.orders.mode === "firing" && this.targetUnit && this.targetUnit.id !== enemy.id) {
      // Another target: the one on show is dropped unless it was held.
      this.aimAt = null;
      this.called = null;
    }
    this.targetUnit = enemy;
    if (this.orders.mode === "firing") {
      // A held target clicked again comes back to the table with its weapons ticked, to change or hold again.
      const again = this.held.find((h) => h.targetId === enemy.id);
      if (again) {
        this.held = this.held.filter((h) => h !== again);
        this.aimAt = again.aimAt;
        this.called = again.called;
        this.showHeld();
      }
      const declared = this.declared();
      const plan = await this.request<AttackPlanFrame>({
        type: "planAttack",
        unitId: id,
        targetId: enemy.id,
        ...(this.twist !== null ? { twist: this.twist } : {}),
        ...(this.flipArms ? { flipArms: true } : {}),
        ...(this.aimAt !== null ? { aimAt: this.aimAt } : {}),
        ...(this.called !== null ? { called: this.called } : {}),
        ...(declared.length ? { declared } : {}),
      });
      if (!plan || plan.type !== "attackPlan" || this.actor !== id || this.targetUnit?.id !== enemy.id) return;
      this.attackPlan = plan;
      this.host.overlay.setArc(plan.arc ?? []);
      const usable = plan.weapons.filter((w) => w.canFire && w.toHit !== null).map((w) => w.weaponId);
      this.chosenWeapons = new Set(again ? usable.filter((w) => again.weaponIds.includes(w)) : usable);
    } else {
      const plan = await this.request<PhysicalPlanFrame>({ type: "planPhysical", unitId: id, targetId: enemy.id });
      if (!plan || plan.type !== "physicalPlan" || this.actor !== id) return;
      this.physicalPlan = plan;
      const possible = plan.options.filter((o) => o.toHit !== null);
      // Pre-select the likeliest hit (lowest to-hit number, then most damage); the player can change it.
      possible.sort((a, b) => a.toHit! - b.toHit! || b.damage - a.damage);
      this.chosenPhysical = possible[0]?.attack ?? null;
    }
    this.render();
  }

  private movementClick(hex: Position, mineThere: UnitView | undefined): boolean {
    const unit = this.unit(this.actor);
    if (!unit) return false;
    if (!unit.deployed && !this.deployAt) {
      if (!this.host.overlay.isDeployHex(hex.x, hex.y)) {
        this.host.toast(`${hexLabel(hex.x, hex.y)} is not a deployment hex for ${unit.name}.`);
        return true;
      }
      this.deployAt = hex;
      this.deployFacing = facingTowards(hex, this.boardMiddle());
      this.host.overlay.setDeployHexes([]);
      this.host.overlay.setPick(hex);
      void this.loadEnvelope();
      this.render();
      return true;
    }
    if (this.destination && this.destination.x === hex.x && this.destination.y === hex.y) {
      this.rotate(1);
      return true;
    }
    const own = mineThere?.id === this.actor || (this.deployAt && this.deployAt.x === hex.x && this.deployAt.y === hex.y);
    if (!this.host.overlay.envelopeAt(hex.x, hex.y) && !own) {
      this.host.toast(`The engine found no legal path to ${hexLabel(hex.x, hex.y)} in this gear.`);
      return true;
    }
    this.destination = hex;
    this.facing = null;
    // The hover preview is the plan only if it ends on the clicked hex; otherwise wait for the clicked hex's plan.
    if (!(this.plan?.end && this.plan.end.x === hex.x && this.plan.end.y === hex.y)) this.plan = null;
    void this.planTo(hex, null, false);
    return true;
  }

  private deploymentClick(hex: Position): boolean {
    if (!this.host.overlay.isDeployHex(hex.x, hex.y)) {
      this.host.toast(`${hexLabel(hex.x, hex.y)} is not a legal deployment hex.`);
      return true;
    }
    this.deployAt = hex;
    this.deployFacing = facingTowards(hex, this.boardMiddle());
    this.host.overlay.setPick(hex);
    this.render();
    return true;
  }

  private boardMiddle(): Position {
    const b = this.state?.boards[0];
    return b ? { x: Math.floor(b.width / 2), y: Math.floor(b.height / 2) } : { x: 0, y: 0 };
  }

  // -------------------------------------------------------------------------------------------------------------
  // Commands
  // -------------------------------------------------------------------------------------------------------------

  private async send(request: CommandRequest, unitId: number | null): Promise<void> {
    if (this.busy) return;
    this.busy = true;
    this.render();
    try {
      const ack = await this.request<ReplyFrame>(request);
      if (!ack || ack.type !== "ack") return;
      if (!ack.sent) {
        this.host.toast(`Not sent: ${ack.message ?? ack.code}`);
        return;
      }
      if (unitId !== null && this.state) this.watch(unitId, this.state);
    } finally {
      this.busy = false;
      this.render();
    }
  }

  private move(standStill = false): Promise<void> {
    const id = this.actor;
    if (id === null) return Promise.resolve();
    const request: CommandRequest = standStill
      ? { type: "move", unitId: id }
      : {
          type: "move",
          unitId: id,
          gear: this.gear,
          ...(this.destination ? { to: this.destination } : {}),
          ...(this.facing !== null ? { facing: this.facing } : {}),
          ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
          ...(this.steps.length ? { steps: this.steps } : {}),
          ...(this.melee && this.meleeTarget
            ? { attack: this.melee, targetId: this.meleeTarget.id, gear: this.melee === "dfa" ? "jump" : this.gear }
            : {}),
        };
    return this.send(request, id);
  }

  private fire(): Promise<void> {
    const id = this.actor;
    const plan = this.attackPlan;
    if (id === null || (!plan && !this.held.length)) return Promise.resolve();
    const unit = this.unit(id);
    const twist = this.twist !== null && this.twist !== unit?.secondaryFacing ? this.twist : null;
    const current = plan && this.chosenWeapons.size > 0;
    const declared = this.declared();
    return this.send(
      {
        type: "fire",
        unitId: id,
        ...(current ? { targetId: plan.targetId, weaponIds: [...this.chosenWeapons] } : { weaponIds: [] }),
        ...(twist !== null ? { twist } : {}),
        ...(this.flipArms ? { flipArms: true } : {}),
        ...(current && this.aimAt !== null ? { aimAt: this.aimAt } : {}),
        ...(current && this.called !== null ? { called: this.called } : {}),
        ...(declared.length ? { declared } : {}),
      },
      id,
    );
  }

  /**
   * Unjam (0.8 gateways): the path so far plus the engine's `unjam_rac` step, sent at once — as the Java client's
   * Unjam button does; the server resolves the attempt at the end of the firing phase.
   */
  unjam(): Promise<void> {
    const id = this.actor;
    if (id === null || this.orders.mode !== "movement") return Promise.resolve();
    const legPlanned = this.destination && this.plan?.legal;
    const steps = [...(legPlanned ? stepTypes(this.plan!) : this.steps), "unjam_rac"];
    return this.send(
      {
        type: "move",
        unitId: id,
        gear: this.gear,
        steps,
        ...(this.deployAt ? { deployAt: this.deployAt, deployFacing: this.deployFacing } : {}),
      },
      id,
    );
  }

  /** A weapon's mode, or the bin it fires from (0.8 gateways): sent, then the engine's numbers asked for again. */
  private async weaponSetting(request: CommandRequest): Promise<void> {
    const ack = await this.request<ReplyFrame>(request);
    if (!ack || ack.type !== "ack") return;
    if (!ack.sent) {
      this.host.toast(`Not changed: ${ack.message ?? ack.code}`);
      return;
    }
    if (this.targetUnit) void this.target(this.targetUnit);
  }

  /** Aim at a location of the target (0.8 gateways; only what `attackPlan.aimable` offers), or stop aiming. */
  setAim(location: string | null): void {
    if (this.orders.mode !== "firing" || !this.targetUnit) return;
    this.aimAt = location;
    if (location !== null) this.called = null;
    void this.target(this.targetUnit);
  }

  /** A called shot (0.8 gateways; TacOps option): high, low, left, right, or none. */
  setCalled(call: string | null): void {
    if (this.orders.mode !== "firing" || !this.targetUnit) return;
    this.called = call;
    if (call !== null) this.aimAt = null;
    void this.target(this.targetUnit);
  }

  /** Torso twist (0.8 gateways): the engine's numbers and arc are asked for again from that facing. */
  setTwist(facing: number | null): void {
    const unit = this.unit(this.actor);
    if (this.orders.mode !== "firing" || !unit || !this.targetUnit) return;
    this.twist = facing === null || facing === unit.facing ? null : facing;
    this.flipArms = false;
    void this.target(this.targetUnit);
  }

  /** Arms flipped to fire backwards, instead of a twist (0.8 gateways). */
  setFlipArms(flip: boolean): void {
    if (this.orders.mode !== "firing" || !this.targetUnit) return;
    this.flipArms = flip;
    this.twist = null;
    void this.target(this.targetUnit);
  }

  private physical(): Promise<void> {
    const id = this.actor;
    const plan = this.physicalPlan;
    if (id === null || !plan || !this.chosenPhysical) return Promise.resolve();
    return this.send({ type: "physical", unitId: id, targetId: plan.targetId, attack: this.chosenPhysical }, id);
  }

  private pass(): Promise<void> {
    const id = this.actor ?? this.orders.actors[0] ?? null;
    if (id === null) return Promise.resolve();
    return this.send({ type: "pass", unitId: id }, id);
  }

  private deploy(): Promise<void> {
    const id = this.actor;
    if (id === null || !this.deployAt) return Promise.resolve();
    return this.send({ type: "deploy", unitId: id, at: this.deployAt, facing: this.deployFacing }, id);
  }

  private done(): Promise<void> {
    return this.send({ type: "done" }, null);
  }

  /** After an order: if a few seconds later it is still our turn and the unit has not acted, the server refused it. */
  private watch(unitId: number, state: StateFrame): void {
    if (this.pending) clearTimeout(this.pending.timer);
    const pending: Pending = {
      unitId,
      phase: state.phase,
      round: state.round,
      timer: setTimeout(() => {
        if (this.pending !== pending) return;
        this.pending = null;
        const now = this.state;
        const unit = now?.units.find((u) => u.id === unitId);
        if (now && now.phase === pending.phase && now.round === pending.round && now.activePlayerId === this.playerId && unit && !unit.done) {
          this.host.toast(`The server did not accept that order for ${unit.name} — it is still your turn. Check the plan and try again.`);
          const actor = this.actor;
          this.reset();
          if (actor !== null) void this.selectActor(actor);
        }
      }, REJECTION_CHECK_MS),
    };
    this.pending = pending;
  }

  private checkPending(state: StateFrame): void {
    const p = this.pending;
    if (!p) return;
    const unit = state.units.find((u) => u.id === p.unitId);
    if (state.phase !== p.phase || state.round !== p.round || !unit || unit.done) {
      clearTimeout(p.timer);
      this.pending = null;
    }
  }

  // -------------------------------------------------------------------------------------------------------------
  // Panel
  // -------------------------------------------------------------------------------------------------------------

  private button(label: string, title: string, action: () => void, primary = false, disabled = false): HTMLButtonElement {
    const b = h("button", { class: primary ? "primary" : undefined, title, disabled: disabled || this.busy }, label);
    b.addEventListener("click", action);
    return b;
  }

  private render(): void {
    const state = this.state;
    if (this.playerId === null || !state) {
      replace(this.body);
      this.host.changed?.();
      return;
    }
    const mode = this.orders.mode;
    this.headline.textContent = this.orders.headline;
    this.section.classList.toggle("my-turn", ACTING_MODES.has(mode) || mode === "acknowledge");
    const parts: (Node | null)[] = [];
    // The minefield phase is the player's, not a unit's: no unit to pick.
    if (ACTING_MODES.has(mode) && mode !== "minefields") parts.push(this.actorPicker());
    if (mode === "acknowledge") {
      parts.push(this.button("Done", "Tell the server you are done with this phase (Enter)", () => void this.done(), true));
    } else if (mode === "waiting") {
      parts.push(this.playersDone(state));
    } else if (mode === "movement") {
      parts.push(...this.movementPanel());
    } else if (mode === "firing") {
      parts.push(...this.firingPanel());
    } else if (mode === "physical") {
      parts.push(...this.physicalPanel());
    } else if (mode === "deployment") {
      parts.push(...this.deploymentPanel());
    } else if (mode === "minefields") {
      parts.push(...this.minefieldsPanel());
    } else if (mode === "pass") {
      parts.push(
        h("p", { class: "hint" }, `The web client has no orders for the ${state.phase.replace(/_/g, " ")} phase yet; pass to continue.`),
        this.button("Pass", "End this unit's turn without orders (Enter)", () => void this.pass(), true),
      );
    }
    replace(this.body, ...parts);
    this.host.changed?.();
  }

  private actorPicker(): HTMLElement {
    const actors = this.orders.actors.map((id) => this.unit(id)).filter((u): u is UnitView => !!u);
    if (!actors.length) return h("p", { class: "hint" }, "None of your units can act right now.");
    return h(
      "div",
      { class: "actors" },
      ...actors.map((u) => {
        const b = h("button", { class: `small${u.id === this.actor ? " on" : ""}`, title: `#${u.id}` }, u.name);
        b.addEventListener("click", () => void this.selectActor(u.id));
        return b;
      }),
    );
  }

  private playersDone(state: StateFrame): HTMLElement {
    return h(
      "ul",
      { class: "done-list" },
      ...state.players
        .filter((p) => !p.observer || !p.ghost)
        .map((p) =>
          h(
            "li",
            {},
            h("span", { class: "swatch", style: `background:${playerColour(state.players, p.id)}` }),
            p.name,
            h("span", { class: `tag ${p.done ? "ok" : ""}` }, p.ghost ? "no one" : p.done ? "done" : "…"),
          ),
        ),
    );
  }

  private movementPanel(): (Node | null)[] {
    const unit = this.unit(this.actor);
    if (!unit) return [h("p", { class: "hint" }, "Select one of your units (click it, or a button above).")];
    const gears: [Gear, string][] = [
      ["walk", "Walk/Run"],
      ["backwards", "Backwards"],
    ];
    if (unit.move.jump > 0) gears.push(["jump", "Jump"]);
    const gearRow = h(
      "div",
      { class: "gears" },
      ...gears.map(([g, label]) => {
        const b = h("button", { class: `small${g === this.gear ? " on" : ""}` }, label);
        b.addEventListener("click", () => {
          this.gear = g;
          this.steps = [];
          this.destination = null;
          this.facing = null;
          this.plan = null;
          this.host.overlay.setPlan(null);
          void this.loadEnvelope();
        });
        return b;
      }),
    );
    const walkOn = !unit.deployed;
    const lines: (Node | null)[] = [gearRow];
    if (walkOn && !this.deployAt) {
      lines.push(h("p", { class: "hint" }, `${unit.name} enters the map this turn: click a highlighted deployment hex.`));
      return lines;
    }
    if (walkOn && this.deployAt) {
      lines.push(
        h(
          "p",
          { class: "hint" },
          `Entering at ${hexLabel(this.deployAt.x, this.deployAt.y)} facing ${FACING_NAMES[this.deployFacing]} `,
          this.button("↺", "Turn the entry facing left (Shift+R)", () => this.rotate(-1)),
          this.button("↻", "Turn the entry facing right (R)", () => this.rotate(1)),
        ),
      );
    }
    const plan = this.plan;
    const planned = Boolean(this.destination || this.steps.length);
    // Charge / death from above (0.8 gateways): pick the attack, then the target; the engine previews the odds.
    const meleeButton = (kind: "charge" | "dfa", label: string, title: string) => {
      const b = this.button(label, title, () => this.startMelee(kind));
      b.classList.toggle("on", this.melee === kind);
      b.setAttribute("aria-pressed", String(this.melee === kind));
      return b;
    };
    lines.push(
      h(
        "div",
        { class: "steps" },
        meleeButton("charge", "Charge", "Charge an enemy that has finished moving: click it, the engine shows the odds and damage"),
        unit.move.jump > 0
          ? meleeButton("dfa", "DFA", "Death from above: jump onto an enemy that has finished moving; the engine shows the odds")
          : null,
      ),
    );
    // Clearing a minefield (0.9 envelopes list what infantry can clear where it stands).
    if (this.clearing) {
      const c = this.clearing;
      lines.push(
        h(
          "div",
          { class: "plan" },
          `Clear the ${mineName(c.type).toLowerCase()} minefield here (density ${c.density}): cleared on ${c.clearOn}+, set off on ${c.accidentOn} or less.`,
        ),
        h(
          "div",
          { class: "actions" },
          this.button("Clear!", "Spend this unit's turn clearing the minefield (Enter)", () => void this.clearMine(), true),
          this.button("Cancel", "Back to moving (Esc)", () => void this.cancel()),
        ),
      );
      return lines;
    }
    if (this.melee) {
      const attack = plan?.attack;
      const name = this.melee === "charge" ? "Charge" : "Death from above";
      lines.push(
        attack
          ? h(
              "div",
              { class: `plan ${plan!.legal && attack.toHit !== null ? "" : "illegal"}`, title: attack.reason },
              `${name} ${this.meleeTarget?.name ?? `#${attack.targetId}`}: ${attack.toHit !== null ? `${attack.toHit}+` : attack.toHitText}` +
                ` · deals ${attack.damage} · takes ${attack.damageTaken}${attack.toHit === null ? ` — ${attack.reason}` : ""}`,
            )
          : h("p", { class: "hint" }, `${name}: click an enemy that has finished moving.`),
      );
      for (const roll of plan?.rolls ?? []) lines.push(h("div", { class: "psr" }, `Piloting roll ${roll}`));
      lines.push(
        h(
          "div",
          { class: "actions" },
          this.button(name === "Charge" ? "Charge!" : "Jump!", "Move and declare this attack (Enter)", () => void this.move(), true, !(plan?.legal && attack?.toHit != null)),
          this.button("Cancel", "Back to moving (Esc)", () => void this.cancel()),
        ),
      );
      return lines;
    }
    // Step by step (0.8 gateways): one hex or turn at a time; the plan line shows MP used and left after each.
    lines.push(
      h(
        "div",
        { class: "steps" },
        this.button("↑ Step", "One step forward (W)", () => this.addStep("forwards")),
        this.button("↓ Back", "One step backwards (S)", () => this.addStep("backwards")),
        this.button("↶", "Turn left one hexside (Shift+R)", () => this.addStep("turn_left")),
        this.button("↷", "Turn right one hexside (R)", () => this.addStep("turn_right")),
        this.button("⌫", "Take back the last step (Backspace)", () => void this.undoStep(), false, !planned),
      ),
    );
    // Stance (0.8 gateways): what the engine's rules allow where the path ends; MP and any piloting roll show below.
    const stances = this.envelope?.stances ?? [];
    if (stances.length) {
      lines.push(
        h(
          "div",
          { class: "steps" },
          ...stances.map((step) =>
            this.button(STANCE_LABELS[step] ?? step, STANCE_TITLES[step] ?? step, () => this.stance(step)),
          ),
        ),
      );
    }
    if (!planned) {
      lines.push(
        h(
          "p",
          { class: "hint" },
          `Walk ${unit.move.walk} · run ${unit.move.run}${unit.move.jump ? ` · jump ${unit.move.jump}` : ""} MP. ` +
            "Hover a highlighted hex to see the path, click it to plan (again, or R, to turn) — or go step by step.",
        ),
      );
    }
    if (plan && planned) {
      const left = Math.max(0, (plan.maxMp ?? plan.mpUsed) - plan.mpUsed);
      lines.push(
        h(
          "div",
          { class: `plan ${plan.legal ? "" : "illegal"}` },
          `${plan.end ? hexLabel(plan.end.x, plan.end.y) : "?"} facing ${FACING_NAMES[plan.facing]} · ${plan.mpUsed}` +
            `${plan.maxMp !== undefined ? ` of ${plan.maxMp} MP · ${left} left` : " MP"} · ${plan.moveType}${plan.legal ? "" : " · not legal"} `,
          this.button("↺", "Turn left (Shift+R)", () => this.rotate(-1)),
          this.button("↻", "Turn right (R)", () => this.rotate(1)),
        ),
      );
      for (const roll of plan.rolls ?? []) lines.push(h("div", { class: "psr" }, `Piloting roll ${roll}`));
    }
    lines.push(
      h(
        "div",
        { class: "actions" },
        this.button("Move", "Send this move to the server (Enter)", () => void this.move(), true, !(plan?.legal && planned)),
        walkOn
          ? this.button("Enter only", "Enter the map at the chosen hex and stop (Enter)", () => void this.move(), false, !this.deployAt)
          : this.button("Stand still", "End this unit's movement without moving", () => void this.move(true)),
        this.button("Clear", "Drop the plan (Esc)", () => void this.cancel()),
        this.envelope?.canUnjam
          ? this.button("Unjam", "Spend the turn clearing the jammed autocannon (the unit stops where the path ends)", () => void this.unjam())
          : null,
        ...(this.envelope?.clearable ?? []).map((c) =>
          this.button(
            `Clear ${mineName(c.type).toLowerCase()} minefield`,
            `Spend the turn clearing the ${mineName(c.type).toLowerCase()} minefield where the unit stands`,
            () => this.startClear(c),
          ),
        ),
      ),
    );
    return lines;
  }

  /** The minefield deployment phase (0.9): types with how many are left, density, the placed minefields, Lay. */
  private minefieldsPanel(): (Node | null)[] {
    const a = this.allotment;
    if (!a) return [h("p", { class: "hint" }, "Asking the server which minefields you can lay…")];
    const lines: (Node | null)[] = [];
    if (!a.mines.length) {
      lines.push(h("p", { class: "hint" }, "You have no minefields left to lay — Lay none to go on."));
    } else {
      lines.push(
        h(
          "div",
          { class: "torso mine-types" },
          h("span", { class: "k" }, "Lay"),
          ...a.mines.map((m) => {
            const left = this.minesLeft(m.type);
            const b = this.button(`${mineName(m.type)} ×${left}`, `Place ${mineName(m.type).toLowerCase()} minefields (${left} left)`, () => this.setMineType(m.type), false, left <= 0);
            b.classList.toggle("on", this.mineType === m.type);
            b.setAttribute("aria-pressed", String(this.mineType === m.type));
            return b;
          }),
        ),
      );
      const density = h("select", { class: "setting", "aria-label": "Minefield density", title: "The damage the minefield does" }) as HTMLSelectElement;
      for (const d of a.densities) density.append(h("option", { value: String(d) }, String(d)));
      density.value = String(this.mineDensity);
      density.addEventListener("change", () => {
        this.mineDensity = Number(density.value);
        this.render();
      });
      const row: (Node | null)[] = [h("span", { class: "k" }, "Density"), density];
      if (this.mineType === "vibrabomb") {
        const setting = h("input", {
          type: "number",
          class: "setting",
          min: String(a.minSetting),
          max: String(a.maxSetting),
          step: "5",
          "aria-label": "Vibrabomb setting in tons",
          title: `The weight (tons, ${a.minSetting}–${a.maxSetting}) that sets the vibrabomb off`,
        }) as HTMLInputElement;
        setting.value = String(this.mineSetting);
        setting.addEventListener("change", () => {
          const v = Math.round(Number(setting.value));
          this.mineSetting = Math.min(Math.max(Number.isFinite(v) ? v : a.minSetting, a.minSetting), a.maxSetting);
          this.render();
        });
        row.push(h("span", { class: "k" }, "Sets off at ≥ t"), setting);
      }
      lines.push(h("div", { class: "torso" }, ...row));
      if (!this.planted.length) lines.push(h("p", { class: "hint" }, "Click a hex to place a minefield there; click it again to take it back."));
    }
    for (const m of this.planted) {
      lines.push(
        h(
          "div",
          { class: "held" },
          h("span", { class: "k" }, "Mine"),
          `${hexLabel(m.at.x, m.at.y)} · ${mineName(m.type)} ${m.density ?? ""}${m.setting !== undefined ? `, ≥${m.setting} t` : ""}`,
          this.button("✕", "Take this minefield back", () => {
            this.planted = this.planted.filter((x) => x !== m);
            this.showPlanted();
            this.render();
          }),
        ),
      );
    }
    const n = this.planted.length;
    lines.push(
      h(
        "div",
        { class: "actions" },
        this.button(n ? `Lay ${n}` : "Lay", "Lay the placed minefields (Enter)", () => void this.layMines(this.planted), true, !n),
        this.button("Lay none", "Lay no minefields (any not placed are lost)", () => void this.layMines([])),
      ),
    );
    return lines;
  }

  private firingPanel(): (Node | null)[] {
    const unit = this.unit(this.actor);
    if (!unit) return [h("p", { class: "hint" }, "Select one of your units.")];
    const plan = this.attackPlan;
    const lines: (Node | null)[] = [];
    lines.push(...this.heldRows());
    if (!plan) {
      lines.push(
        h(
          "p",
          { class: "hint" },
          this.held.length
            ? "Click another enemy to split your fire, or Fire to declare what is held."
            : `Click an enemy unit to see ${unit.name}'s weapons against it.`,
        ),
      );
    } else {
      const target = this.unit(plan.targetId);
      const role = this.roleText(plan.targetId);
      lines.push(
        h(
          "div",
          { class: "plan" },
          `Target: ${target?.name ?? `#${plan.targetId}`} · range ${plan.range}`,
          role ? h("span", { class: `role${role.primary ? " primary" : ""}`, title: role.title }, ` · ${role.text}`) : null,
        ),
      );
      const torso = this.torsoRow(unit, plan);
      if (torso) lines.push(torso);
      lines.push(...this.aimRows(plan));
      const table = h(
        "table",
        { class: "weapons" },
        h("tr", { class: "head" }, h("th", {}), h("th", {}, "Weapon"), h("th", { class: "num" }, "To-hit"), h("th", { class: "num" }, "Ammo"), h("th", { class: "num", title: "Heat each weapon adds" }, "Heat")),
      );
      for (const w of plan.weapons) {
        const usable = w.canFire && w.toHit !== null;
        const box = h("input", { type: "checkbox", disabled: !usable }) as HTMLInputElement;
        box.checked = this.chosenWeapons.has(w.weaponId);
        box.addEventListener("change", () => {
          if (box.checked) this.chosenWeapons.add(w.weaponId);
          else this.chosenWeapons.delete(w.weaponId);
          this.render();
        });
        table.append(
          h(
            "tr",
            { class: usable ? "" : "off", title: w.reason },
            h("td", {}, box),
            h(
              "td",
              {},
              `${w.name} `,
              h("span", { class: "loc" }, w.location),
              plan.aimAt && w.aimable ? h("span", { class: "aimed", title: `Aimed at ${plan.aimAt}` }, " ✓") : null,
              w.jammed ? h("span", { class: "jam", title: "Jammed: unjam it in the movement phase" }, " jammed") : null,
              ...this.weaponSettings(unit.id, w),
            ),
            h("td", { class: "num" }, w.toHit !== null ? `${w.toHit}+` : w.toHitText),
            h("td", { class: "num" }, w.shotsLeft !== null ? `${w.shotsLeft}` : ""),
            h("td", { class: "num heat" }, w.heat !== undefined ? `${w.heat}` : ""),
          ),
        );
      }
      lines.push(table);
      // What the ticked (and held) weapons would do to the unit's heat (0.8 gateways send each weapon's heat).
      const planned = plan.weapons.filter((w) => this.chosenWeapons.has(w.weaponId)).reduce((sum, w) => sum + (w.heat ?? 0), 0);
      const gauge = heatGauge(unit, planned + this.held.reduce((sum, held) => sum + held.heat, 0));
      if (gauge) lines.push(gauge);
    }
    const count = this.chosenCount;
    lines.push(
      h(
        "div",
        { class: "actions" },
        this.button(
          count ? `Fire ${count}` : "Fire",
          this.held.length ? "Declare the held and ticked weapon attacks together (Enter)" : "Declare these weapon attacks (Enter)",
          () => void this.fire(),
          true,
          !count,
        ),
        // Split fire (0.9 gateways answer with each target's role).
        plan && plan.targets !== undefined
          ? this.button(
              "+ Target",
              "Hold the ticked weapons for this target and pick another enemy to fire at too (T)",
              () => this.holdTarget(),
              false,
              !this.chosenWeapons.size,
            )
          : null,
        this.button("No attack", "End this unit's firing without attacking", () => void this.send({ type: "fire", unitId: unit.id, weaponIds: [] }, unit.id)),
      ),
    );
    return lines;
  }

  /**
   * A target's role among this turn's targets, as the engine judged it in the latest plan (only shown once there is
   * more than one target): the primary, or a secondary one with its to-hit modifier.
   */
  private roleText(targetId: number): { text: string; title: string; primary: boolean } | null {
    const targets = this.attackPlan?.targets ?? [];
    if (targets.length < 2) return null;
    const role = targets.find((t) => t.targetId === targetId);
    if (!role) return null;
    if (role.primary) return { text: "primary target", title: "No secondary-target modifier (the engine's primary target)", primary: true };
    if (role.modifier === null) return { text: "can't be a secondary target", title: role.reason ?? "", primary: false };
    return { text: `secondary target +${role.modifier}`, title: role.reason ?? "secondary target modifier", primary: false };
  }

  /** The targets whose weapons are held (0.9): name, weapon count, the engine's role; ✕ drops one. */
  private heldRows(): Node[] {
    return this.held.map((held) => {
      const target = this.unit(held.targetId);
      const role = this.roleText(held.targetId);
      const n = held.weaponIds.length;
      return h(
        "div",
        { class: "held" },
        h("span", { class: "k" }, "Held"),
        `${target?.name ?? `#${held.targetId}`} — ${n} weapon${n === 1 ? "" : "s"}${held.aimAt ? ` aimed at ${held.aimAt}` : ""}${held.called ? ` called ${held.called}` : ""}`,
        role ? h("span", { class: `role${role.primary ? " primary" : ""}`, title: role.title }, ` · ${role.text}`) : null,
        this.button("✕", `Don't fire at ${target?.name ?? "this target"}`, () => {
          this.held = this.held.filter((x) => x !== held);
          this.showHeld();
          if (this.targetUnit) void this.target(this.targetUnit);
          else this.render();
        }),
      );
    });
  }

  /**
   * Aimed shots: the target's paper doll, its aimable locations as buttons (only when the engine's aiming mode allows
   * one). Called shots: High / Low / Left / Right when the option is on. Both from the 0.8 attack plan.
   */
  private aimRows(plan: AttackPlanFrame): Node[] {
    const rows: Node[] = [];
    const target = this.unit(plan.targetId);
    const aimable = plan.aimable ?? [];
    if (target && plan.aimMode && plan.aimMode !== "none" && aimable.length) {
      const doll = locationReadout(target, (abbr) => this.setAim(plan.aimAt === abbr ? null : abbr), plan.aimAt, new Set(aimable));
      const why = plan.aimMode === "immobile" ? "the target can't move" : "your targeting computer is in aimed-shot mode";
      rows.push(
        h(
          "div",
          { class: "aim" },
          h("span", { class: "k" }, "Aim"),
          plan.aimAt ? `at ${plan.aimAt} — weapons that can aim (✓) use it` : `Pick a location to aim at (${why})`,
          plan.aimAt ? this.button("Not aimed", "Fire without aiming", () => this.setAim(null)) : null,
        ),
      );
      if (doll) rows.push(doll);
    }
    const calls = plan.calls ?? [];
    if (calls.length) {
      rows.push(
        h(
          "div",
          { class: "torso" },
          h("span", { class: "k" }, "Call"),
          ...[...calls, "none"].map((c) => {
            const on = (plan.called ?? "none") === c;
            const b = this.button(c === "none" ? "No call" : c[0]!.toUpperCase() + c.slice(1), c === "none" ? "No called shot" : `Call the shot ${c} (+3 to-hit)`, () =>
              this.setCalled(c === "none" ? null : c),
            );
            b.classList.toggle("on", on);
            b.setAttribute("aria-pressed", String(on));
            return b;
          }),
        ),
      );
    }
    return rows;
  }

  /** Mode and ammunition menus for a weapon that has a choice (0.8 attack plans list them). */
  private weaponSettings(unitId: number, w: AttackPlanFrame["weapons"][number]): Node[] {
    const menus: Node[] = [];
    const menu = (label: string, options: [string, string][], current: string, change: (value: string) => void) => {
      const select = h("select", { class: "setting", "aria-label": label, title: label }) as HTMLSelectElement;
      for (const [value, text] of options) select.append(h("option", { value }, text));
      select.value = current;
      select.addEventListener("change", () => change(select.value));
      return select;
    };
    if ((w.modes ?? []).length >= 2) {
      menus.push(
        menu(`Mode of ${w.name}`, w.modes.map((m) => [m, m]), w.mode ?? "", (mode) =>
          void this.weaponSetting({ type: "setMode", unitId, weaponId: w.weaponId, mode }),
        ),
      );
    }
    if ((w.ammo ?? []).length >= 2) {
      menus.push(
        menu(
          `Ammunition for ${w.name}`,
          w.ammo.map((a) => [String(a.ammoId), `${a.name} (${a.shots})`]),
          String(w.ammoId ?? ""),
          (ammoId) => void this.weaponSetting({ type: "setAmmo", unitId, weaponId: w.weaponId, ammoId: Number(ammoId) }),
        ),
      );
    }
    return menus;
  }

  /** Twist the torso a hexside either way, or flip the arms (0.8 attack plans say what the engine allows). */
  private torsoRow(unit: UnitView, plan: AttackPlanFrame): HTMLElement | null {
    const twists = plan.twists ?? [];
    if (twists.length < 2 && !plan.canFlipArms) return null;
    const left = rotate(unit.facing, -1);
    const right = rotate(unit.facing, 1);
    const at = plan.secondaryFacing;
    const choice = (label: string, title: string, on: boolean, action: () => void) => {
      const b = this.button(label, title, action);
      b.classList.toggle("on", on);
      b.setAttribute("aria-pressed", String(on));
      return b;
    };
    return h(
      "div",
      { class: "torso" },
      h("span", { class: "k" }, "Torso"),
      twists.includes(left)
        ? choice("↶ Twist", `Twist the torso one hexside left (to ${FACING_NAMES[left]}): the numbers and the arc follow`, at === left, () => this.setTwist(left))
        : null,
      choice("Ahead", "Keep the torso facing ahead", at === unit.facing && !plan.armsFlipped, () => this.setTwist(null)),
      twists.includes(right)
        ? choice("Twist ↷", `Twist the torso one hexside right (to ${FACING_NAMES[right]}): the numbers and the arc follow`, at === right, () => this.setTwist(right))
        : null,
      plan.canFlipArms
        ? choice("Flip arms", "Flip the arms to fire backwards (instead of twisting)", plan.armsFlipped, () => this.setFlipArms(!plan.armsFlipped))
        : null,
    );
  }

  private physicalPanel(): (Node | null)[] {
    const unit = this.unit(this.actor);
    if (!unit) return [h("p", { class: "hint" }, "Select one of your units.")];
    const plan = this.physicalPlan;
    const lines: (Node | null)[] = [];
    if (!plan) {
      lines.push(h("p", { class: "hint" }, `Click an adjacent enemy unit to see ${unit.name}'s physical attacks.`));
    } else {
      const list = h("div", { class: "physical" });
      for (const o of plan.options) {
        const radio = h("input", { type: "radio", name: "physical", disabled: o.toHit === null }) as HTMLInputElement;
        radio.checked = this.chosenPhysical === o.attack;
        radio.addEventListener("change", () => {
          this.chosenPhysical = o.attack;
          this.render();
        });
        list.append(
          h(
            "label",
            { class: o.toHit === null ? "off" : "", title: o.reason },
            radio,
            ` ${o.attack.replace("-", " ")} `,
            h("span", { class: "num" }, o.toHit !== null ? `${o.toHit}+` : o.toHitText),
            o.damage ? h("span", { class: "loc" }, ` ${o.damage} dmg`) : null,
          ),
        );
      }
      lines.push(list);
    }
    lines.push(
      h(
        "div",
        { class: "actions" },
        this.button("Attack", "Declare this physical attack (Enter)", () => void this.physical(), true, !(plan && this.chosenPhysical)),
        this.button("No attack", "End this unit's physical phase without attacking", () => void this.send({ type: "fire", unitId: unit.id, weaponIds: [] }, unit.id)),
      ),
    );
    return lines;
  }

  private deploymentPanel(): (Node | null)[] {
    const unit = this.unit(this.actor);
    if (!unit) return [h("p", { class: "hint" }, "Select a unit to deploy.")];
    const lines: (Node | null)[] = [];
    if (!this.deployAt) {
      lines.push(h("p", { class: "hint" }, `Click a highlighted hex to deploy ${unit.name}.`));
    } else {
      lines.push(
        h(
          "div",
          { class: "plan" },
          `${hexLabel(this.deployAt.x, this.deployAt.y)} facing ${FACING_NAMES[this.deployFacing]} `,
          this.button("↺", "Turn left (Shift+R)", () => this.rotate(-1)),
          this.button("↻", "Turn right (R)", () => this.rotate(1)),
        ),
      );
    }
    lines.push(
      h(
        "div",
        { class: "actions" },
        this.button("Deploy", "Deploy here (Enter)", () => void this.deploy(), true, !this.deployAt),
        this.button("Clear", "Pick another hex (Esc)", () => void this.cancel()),
      ),
    );
    return lines;
  }
}

/** The step types of a plan, as `steps` to send back (the gear and the walk-on add their own first steps). */
export function stepTypes(plan: MovePlanFrame): string[] {
  return plan.steps.map((s) => s.step).filter((s) => s !== "start_jump" && s !== "deploy");
}

const STANCE_LABELS: Readonly<Record<string, string>> = {
  go_prone: "Go prone",
  get_up: "Stand up",
  careful_stand: "Careful stand",
  hull_down: "Hull down",
};

const STANCE_TITLES: Readonly<Record<string, string>> = {
  go_prone: "Drop prone (1 MP): harder to hit from afar, easier up close",
  get_up: "Stand up: costs MP and a piloting roll — a failed roll means a fall",
  careful_stand: "Stand up carefully: all your walking MP, an easier piloting roll",
  hull_down: "Go hull down: hide the legs behind cover",
};
