// @vitest-environment happy-dom
// MegaMek web client - the real PlayController driven through deployment, movement and firing: its planning step,
// and Done enabled exactly when Enter sends an order (UX U1/U3). GPLv3, part of MegaMek.
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { actionStates } from "../src/guide/actions";
import { PlayController } from "../src/play/controller";
import { OverlayLayer } from "../src/play/overlayLayer";
import { Requests, type ReplyFrame } from "../src/play/requests";
import type { CommandRequest, MineClearing, PlayerView, StateFrame, TargetRole, UnitView } from "../src/protocol";

const players: PlayerView[] = [
  { id: 1, name: "Red", team: 1, colour: "red", bot: false, observer: false, ghost: false, done: false },
  { id: 2, name: "Blue", team: 2, colour: "blue", bot: false, observer: false, ghost: false, done: false },
];

const unit = (id: number, ownerId: number, extra: Partial<UnitView> = {}): UnitView => ({
  id,
  name: `Unit ${id}`,
  chassis: "Unit",
  model: String(id),
  unitType: "Mek",
  ownerId,
  owner: null,
  pos: { x: 5, y: 5 },
  boardId: 0,
  facing: 0,
  secondaryFacing: 0,
  elevation: 0,
  tonnage: 50,
  move: { walk: 4, run: 6, jump: 0 },
  armorRemaining: 1,
  armorMax: 1,
  internalRemaining: 1,
  internalMax: 1,
  heat: 0,
  shutdown: false,
  prone: false,
  destroyed: false,
  doomed: false,
  deployed: true,
  done: false,
  removed: false,
  pilot: null,
  icon: null,
  locations: [],
  heatCapacity: null,
  heatBuildup: 0,
  crits: [],
  hullDown: false,
  ...extra,
});

const state = (phase: string, units: UnitView[]): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq: 1,
  gameId: "g",
  phase,
  round: 1,
  activePlayerId: 1,
  boardRevision: 1,
  boards: [{ id: 0, name: "b", width: 16, height: 17 }],
  players,
  units,
  attacks: [],
  log: [],
});

let sent: (CommandRequest & { requestId?: string })[];
let requests: Requests;
let play: PlayController;

const flush = async () => {
  for (let i = 0; i < 10; i++) await Promise.resolve();
};
const last = () => sent.at(-1)!;
type WithoutId<T> = T extends unknown ? Omit<T, "requestId"> : never;
async function reply(frame: WithoutId<ReplyFrame>): Promise<void> {
  requests.receive({ ...frame, requestId: last().requestId! } as ReplyFrame);
  await flush();
}
const done = () =>
  actionStates({
    seated: true,
    connected: true,
    mode: play.mode,
    step: play.step,
    phase: "x",
    canUndo: play.canUndo,
    unit: play.actorUnit?.name ?? null,
    chosen: play.chosenCount,
    acting: null,
    conceded: false,
    back: null,
  }).done;
/** Enter: returns the request it sent, if any. */
function enter(): CommandRequest | null {
  const before = sent.length;
  play.confirm();
  return sent.length > before ? last() : null;
}

beforeEach(() => {
  vi.useFakeTimers();
  sent = [];
  requests = new Requests((r) => (sent.push(r), true), 1000, "t-");
  play = new PlayController({ requests, overlay: new OverlayLayer(() => {}), select: () => {}, toast: () => {} });
  play.setSeat(1);
});
afterEach(() => {
  requests.cancelAll("test over");
  vi.useRealTimers();
});

describe("PlayController steps and Done", () => {
  it("deployment: pick a hex, turn, undo, deploy", async () => {
    play.update(state("deployment", [unit(10, 1, { pos: null, deployed: false })]));
    expect(last().type).toBe("deployOptions"); // the only unit is selected for you
    await reply({ type: "deployEnvelope", unitId: 10, hexes: [{ x: 3, y: 0 }, { x: 4, y: 0 }] });
    expect(play.step).toBe("pick-hex");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull();

    expect(play.click({ x: 3, y: 0 }, [])).toBe(true);
    expect(play.step).toBe("placed");
    expect(play.canUndo).toBe(true);
    expect(done().enabled).toBe(true);

    expect(play.cancel()).toBe(true); // Undo / Esc
    await reply({ type: "deployEnvelope", unitId: 10, hexes: [{ x: 3, y: 0 }, { x: 4, y: 0 }] });
    expect(play.step).toBe("pick-hex");
    expect(play.canUndo).toBe(false);

    play.click({ x: 4, y: 0 }, []);
    play.rotate(1);
    const order = enter();
    expect(order).toMatchObject({ type: "deploy", unitId: 10, at: { x: 4, y: 0 } });
    expect(play.step).toBe("sending");
    expect(done().enabled).toBe(false);
  });

  it("movement: a hover preview is not a plan; a clicked legal path is; walk-on units can just enter", async () => {
    const envelope = [
      { x: 5, y: 6, mp: 1, moveType: "walk", facing: 3 },
      { x: 5, y: 7, mp: 2, moveType: "walk", facing: 3 },
    ];
    play.update(state("movement", [unit(10, 1)]));
    expect(last().type).toBe("moveOptions");
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: envelope });
    expect(play.step).toBe("pick-destination");

    const plan = { type: "movePlan" as const, unitId: 10, gear: "walk", mpUsed: 1, moveType: "walk", end: { x: 5, y: 6 }, facing: 3, steps: [], maxMp: 6, rolls: [] as string[], attack: null };
    play.hover({ x: 5, y: 6 });
    await reply({ ...plan, legal: true });
    expect(play.step).toBe("pick-destination");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull(); // used to send a move without a destination, i.e. stand still

    // Clicking another hex than the previewed one waits for that hex's plan.
    play.click({ x: 5, y: 7 }, []);
    expect(play.step).toBe("planning");
    expect(done().enabled).toBe(false);
    await reply({ ...plan, end: { x: 5, y: 7 }, legal: false });
    expect(play.step).toBe("planned-illegal");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull();

    // Clicking the previewed hex uses the previewed path straight away; turning re-plans.
    play.cancel();
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: envelope });
    play.hover({ x: 5, y: 6 });
    await reply({ ...plan, legal: true });
    play.click({ x: 5, y: 6 }, []);
    expect(play.step).toBe("planned");
    play.rotate(1);
    await reply({ ...plan, legal: true, facing: 4 });
    expect(play.step).toBe("planned");
    expect(done().enabled).toBe(true);
    expect(enter()).toMatchObject({ type: "move", unitId: 10, to: { x: 5, y: 6 }, facing: 4 });
  });

  it("movement step by step (A1): steps, a leg from their end, undo, and Enter moves", async () => {
    play.update(state("movement", [unit(10, 1)]));
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [{ x: 5, y: 7, mp: 2, moveType: "walk", facing: 3 }] });
    const stepPlan = (steps: string[], legal = true) => ({
      type: "movePlan" as const,
      unitId: 10,
      gear: "walk",
      legal,
      mpUsed: steps.length,
      moveType: "walk",
      end: { x: 5, y: 5 + steps.filter((s) => s === "forwards").length },
      facing: 3,
      steps: steps.map((step, i) => ({ x: 5, y: 6, facing: 3, step, mpUsed: i + 1, moveType: "walk", legal })),
      maxMp: 6,
      rolls: [] as string[],
      attack: null,
    });

    play.addStep("forwards");
    expect(last()).toMatchObject({ type: "planMove", unitId: 10, steps: ["forwards"] });
    expect(last()).not.toHaveProperty("to");
    await reply(stepPlan(["forwards"]));
    expect(last()).toMatchObject({ type: "moveOptions", steps: ["forwards"] }); // the envelope from the step's end
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [{ x: 5, y: 8, mp: 3, moveType: "walk", facing: 3 }] });
    expect(play.step).toBe("stepped");
    expect(done()).toMatchObject({ enabled: true, hint: "move" });
    expect(play.section.querySelector(".plan")!.textContent).toContain("1 of 6 MP · 5 left");

    // R with no hex planned is a turn step; Backspace takes it back.
    play.rotate(1);
    expect(last()).toMatchObject({ type: "planMove", steps: ["forwards", "turn_right"] });
    await reply(stepPlan(["forwards", "turn_right"]));
    expect(play.undoStep()).toBe(true);
    expect(last()).toMatchObject({ type: "planMove", steps: ["forwards"] });
    await reply(stepPlan(["forwards"]));

    // A clicked hex goes on from where the steps end; a step after it makes that leg part of the path.
    play.click({ x: 5, y: 8 }, []);
    expect(last()).toMatchObject({ type: "planMove", to: { x: 5, y: 8 }, steps: ["forwards"] });
    await reply({ ...stepPlan(["forwards", "forwards", "forwards"]), end: { x: 5, y: 8 } });
    expect(play.step).toBe("planned");
    play.addStep("turn_left");
    expect(last()).toMatchObject({ type: "planMove", steps: ["forwards", "forwards", "forwards", "turn_left"] });
    expect(last()).not.toHaveProperty("to");
    await reply(stepPlan(["forwards", "forwards", "forwards", "turn_left"]));

    // An illegal step: Done off, Enter does nothing.
    play.addStep("forwards");
    await reply(stepPlan(["forwards", "forwards", "forwards", "turn_left", "forwards"], false));
    expect(play.step).toBe("stepped-illegal");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull();
    play.undoStep();
    await reply(stepPlan(["forwards", "forwards", "forwards", "turn_left"]));

    // Enter: the steps go to the server as one path (it is validated there).
    expect(enter()).toMatchObject({ type: "move", unitId: 10, steps: ["forwards", "forwards", "forwards", "turn_left"] });
    expect(last()).not.toHaveProperty("to");
  });

  it("charge and death from above (A5): pick the attack, click an enemy, the engine's odds, then Enter", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 }, done: true });
    play.update(state("movement", [unit(10, 1, { move: { walk: 4, run: 6, jump: 4 } }), enemy]));
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [] });
    const button = (label: string) => [...play.section.querySelectorAll<HTMLButtonElement>("button")].find((b) => b.textContent === label)!;
    expect(button("DFA")).toBeDefined(); // the unit has jump jets
    button("Charge").click();
    expect(play.step).toBe("melee-target");
    expect(done().enabled).toBe(false);
    play.click({ x: 5, y: 8 }, [enemy]);
    expect(last()).toMatchObject({ type: "planMove", unitId: 10, gear: "walk", attack: "charge", targetId: 20 });
    const plan = (toHit: number | null) => ({
      type: "movePlan" as const,
      unitId: 10,
      gear: "walk",
      legal: toHit !== null,
      mpUsed: 3,
      moveType: "run",
      end: { x: 5, y: 7 },
      facing: 3,
      steps: [{ x: 5, y: 7, facing: 3, step: "charge", mpUsed: 3, moveType: "run", legal: toHit !== null }],
      maxMp: 6,
      rolls: [] as string[],
      attack: { kind: "charge", targetId: 20, toHit, toHitText: toHit === null ? "Impossible" : String(toHit), reason: toHit === null ? "Target must be done with movement" : "", damage: 22, damageTaken: 6 },
    });
    await reply(plan(null));
    expect(play.step).toBe("melee-illegal");
    expect(enter()).toBeNull();
    expect(play.section.querySelector(".plan")!.textContent).toContain("Target must be done with movement");
    play.click({ x: 5, y: 8 }, [enemy]);
    await reply(plan(7));
    expect(play.step).toBe("melee-planned");
    expect(done()).toMatchObject({ enabled: true, hint: "attack" });
    expect(play.section.querySelector(".plan")!.textContent).toBe("Charge Unit 20: 7+ · deals 22 · takes 6");
    expect(enter()).toMatchObject({ type: "move", unitId: 10, attack: "charge", targetId: 20, gear: "walk" });

    // Death from above always jumps.
    await reply({ type: "ack", command: "move", sent: true, code: null, message: null });
    play.cancel();
    await flush();
    button("DFA").click();
    play.click({ x: 5, y: 8 }, [enemy]);
    expect(last()).toMatchObject({ type: "planMove", gear: "jump", attack: "dfa", targetId: 20 });
  });

  it("stance (A6): the envelope's stances are buttons; standing up starts the path afresh", async () => {
    play.update(state("movement", [unit(10, 1)]));
    await reply({ type: "moveEnvelope", canUnjam: false, stances: ["go_prone", "hull_down"], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [] });
    const button = (label: string) => [...play.section.querySelectorAll<HTMLButtonElement>("button")].find((b) => b.textContent === label);
    expect(button("Go prone")).toBeDefined();
    expect(button("Hull down")).toBeDefined();
    expect(button("Stand up")).toBeUndefined();
    play.addStep("forwards");
    expect(last()).toMatchObject({ type: "planMove", steps: ["forwards"] });
    await reply({ type: "movePlan", unitId: 10, gear: "walk", legal: true, mpUsed: 1, moveType: "walk", end: { x: 5, y: 6 }, facing: 0, steps: [], maxMp: 6, rolls: [], attack: null });
    await reply({ type: "moveEnvelope", canUnjam: false, stances: ["get_up", "hull_down"], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [] });
    button("Stand up")!.click();
    expect(last()).toMatchObject({ type: "planMove", steps: ["get_up"] }); // as the Java client's Get Up: a new path
    await reply({
      type: "movePlan",
      unitId: 10,
      gear: "walk",
      legal: true,
      mpUsed: 2,
      moveType: "walk",
      end: { x: 5, y: 5 },
      facing: 0,
      steps: [{ x: 5, y: 5, facing: 0, step: "get_up", mpUsed: 2, moveType: "walk", legal: true }],
      maxMp: 6,
      rolls: ["5: getting up"],
      attack: null,
    });
    expect(play.section.querySelector(".psr")!.textContent).toBe("Piloting roll 5: getting up");
    expect(enter()).toMatchObject({ type: "move", unitId: 10, steps: ["get_up"] });
  });

  it("movement walk-on: entry hex then Enter enters and stops", async () => {
    play.update(state("movement", [unit(10, 1, { pos: null, deployed: false })]));
    expect(last().type).toBe("deployOptions");
    await reply({ type: "deployEnvelope", unitId: 10, hexes: [{ x: 7, y: 0 }] });
    expect(play.step).toBe("pick-entry");
    expect(done().enabled).toBe(false);
    play.click({ x: 7, y: 0 }, []);
    expect(play.step).toBe("entry-placed");
    expect(done()).toMatchObject({ enabled: true, hint: "enter" });
    expect(last().type).toBe("moveOptions"); // the envelope from the entry hex
    await reply({ type: "moveEnvelope", canUnjam: false, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [] });
    expect(enter()).toMatchObject({ type: "move", unitId: 10, deployAt: { x: 7, y: 0 } });
    expect(last()).not.toHaveProperty("to");
  });

  it("firing: pick a target, untick everything, tick again, fire", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1, { heat: 4, heatCapacity: 10 }), enemy]));
    expect(play.step).toBe("pick-target");
    expect(play.click({ x: 5, y: 8 }, [enemy])).toBe(true);
    expect(last()).toMatchObject({ type: "planAttack", unitId: 10, targetId: 20 });
    const weapon = { name: "Medium Laser", location: "RA", toHitText: "7", reason: "", shotsLeft: null, heat: 1, aimable: false, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    await reply({
      type: "attackPlan",
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [
        { ...weapon, weaponId: 1, toHit: 7, canFire: true },
        { ...weapon, weaponId: 2, toHit: null, toHitText: "Impossible", canFire: false },
      ],
      secondaryFacing: 0,
      twists: [],
      canFlipArms: false,
      armsFlipped: false,
      arc: [],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: [] as string[],
      called: null,
      targets: [] as TargetRole[],
    });
    expect(play.step).toBe("aim");
    // No twist or flip possible: no torso row.
    expect(play.section.querySelector(".torso")).toBeNull();
    expect(done()).toMatchObject({ enabled: true, hint: "fire 1" });
    // B3: the weapon table shows each weapon's heat, and the gauge what the ticked ones would do.
    expect([...play.section.querySelectorAll("table.weapons td.heat")].map((td) => td.textContent)).toEqual(["1", "1"]);
    expect(play.section.querySelector(".heat-text")!.textContent).toBe("4 now + 1 planned − 10 sunk → about 0 next turn");

    const box = play.section.querySelector<HTMLInputElement>("table.weapons input:not([disabled])")!;
    box.checked = false;
    box.dispatchEvent(new Event("change"));
    expect(play.step).toBe("aim-none");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull();

    const again = play.section.querySelector<HTMLInputElement>("table.weapons input:not([disabled])")!;
    again.checked = true;
    again.dispatchEvent(new Event("change"));
    expect(enter()).toMatchObject({ type: "fire", unitId: 10, targetId: 20, weaponIds: [1] });
    expect(last()).not.toHaveProperty("twist");
  });

  it("firing with a torso twist (A2): the engine's numbers again from that facing, then fire with it", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1), enemy]));
    play.click({ x: 5, y: 8 }, [enemy]);
    const weapon = { weaponId: 1, name: "Medium Laser", location: "RA", toHit: 7, toHitText: "7", reason: "", canFire: true, shotsLeft: null, heat: 3, aimable: false, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    const plan = (secondaryFacing: number, armsFlipped = false) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [weapon],
      secondaryFacing,
      twists: [5, 0, 1],
      canFlipArms: true,
      armsFlipped,
      arc: [{ x: 5, y: 8 }],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: [] as string[],
      called: null,
      targets: [] as TargetRole[],
    });
    await reply(plan(0));
    const button = (label: string) => [...play.section.querySelectorAll<HTMLButtonElement>(".torso button")].find((b) => b.textContent === label)!;
    expect([...play.section.querySelectorAll(".torso button")].map((b) => b.textContent)).toEqual(["↶ Twist", "Ahead", "Twist ↷", "Flip arms"]);
    expect(button("Ahead").getAttribute("aria-pressed")).toBe("true");

    button("Twist ↷").click();
    expect(last()).toMatchObject({ type: "planAttack", unitId: 10, targetId: 20, twist: 1 });
    await reply(plan(1));
    expect(button("Twist ↷").getAttribute("aria-pressed")).toBe("true");
    expect(enter()).toMatchObject({ type: "fire", weaponIds: [1], twist: 1 });
    expect(last()).not.toHaveProperty("flipArms");
  });

  it("aimed and called shots (A3): pick a location on the target's doll, or call the shot", async () => {
    const biped = ["HD", "CT", "RT", "LT", "RA", "LA", "RL", "LL"].map((abbr) => ({
      abbr,
      name: abbr,
      armor: 10,
      armorMax: 10,
      rear: null,
      rearMax: null,
      internal: 5,
      internalMax: 5,
      destroyed: false,
    }));
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 }, shutdown: true, locations: biped });
    play.update(state("firing", [unit(10, 1), enemy]));
    play.click({ x: 5, y: 8 }, [enemy]);
    const weapon = { weaponId: 1, name: "Medium Laser", location: "RA", toHit: 3, toHitText: "3", reason: "", canFire: true, shotsLeft: null, heat: 3, aimable: true, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    const plan = (extra: { aimAt?: string; called?: string; toHit?: number } = {}) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [{ ...weapon, toHit: extra.toHit ?? 3 }],
      secondaryFacing: 0,
      twists: [] as number[],
      canFlipArms: false,
      armsFlipped: false,
      arc: [],
      aimMode: "immobile",
      aimable: ["HD", "CT", "LT", "RT", "LA", "RA", "LL", "RL"],
      aimAt: extra.aimAt ?? null,
      calls: ["high", "low", "left", "right"],
      called: extra.called ?? null,
      targets: [] as TargetRole[],
    });
    await reply(plan());
    expect(play.section.querySelector(".aim")!.textContent).toContain("the target can't move");
    const head = [...play.section.querySelectorAll<HTMLButtonElement>(".doll button.loc")].find((b) => b.querySelector(".ab")!.textContent === "HD")!;
    head.click();
    expect(last()).toMatchObject({ type: "planAttack", targetId: 20, aimAt: "HD" });
    expect(last()).not.toHaveProperty("called");
    await reply(plan({ aimAt: "HD", toHit: 10 }));
    expect(play.section.querySelector(".doll .chosen .ab")!.textContent).toBe("HD");
    expect(play.section.querySelector("table.weapons .aimed")).not.toBeNull();
    expect(enter()).toMatchObject({ type: "fire", weaponIds: [1], aimAt: "HD" });
  });

  it("a called shot replaces an aim, and goes with the attack (A3)", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1), enemy]));
    play.click({ x: 5, y: 8 }, [enemy]);
    const weapon = { weaponId: 1, name: "AC/5", location: "RT", toHit: 6, toHitText: "6", reason: "", canFire: true, shotsLeft: 10, heat: 1, aimable: false, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    const plan = (called: string | null) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [weapon],
      secondaryFacing: 0,
      twists: [] as number[],
      canFlipArms: false,
      armsFlipped: false,
      arc: [],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: ["high", "low", "left", "right"],
      called,
      targets: [] as TargetRole[],
    });
    await reply(plan(null));
    expect(play.section.querySelector(".aim")).toBeNull();
    const calls = [...play.section.querySelectorAll<HTMLButtonElement>(".torso button")];
    expect(calls.map((b) => b.textContent)).toEqual(["High", "Low", "Left", "Right", "No call"]);
    calls[0]!.click();
    expect(last()).toMatchObject({ type: "planAttack", called: "high" });
    expect(last()).not.toHaveProperty("aimAt");
    await reply(plan("high"));
    expect(enter()).toMatchObject({ type: "fire", weaponIds: [1], called: "high" });
  });

  it("weapon modes and ammunition (A4): menus send the change, then the engine's numbers are asked for again", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1), enemy]));
    play.click({ x: 5, y: 8 }, [enemy]);
    const rac = {
      weaponId: 3,
      name: "Rotary AC/5",
      location: "RA",
      toHit: 5,
      toHitText: "5",
      reason: "",
      canFire: true,
      shotsLeft: 20,
      heat: 1,
      aimable: false,
      modes: ["Single", "2-shot", "4-shot", "6-shot"],
      mode: "Single",
      ammo: [
        { ammoId: 7, name: "IS Rotary AC/5 Ammo", shots: 20 },
        { ammoId: 8, name: "IS Rotary AC/5 Ammo", shots: 20 },
      ],
      ammoId: 7,
      jammed: false,
    };
    const plan = (weapon: typeof rac) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [weapon],
      secondaryFacing: 0,
      twists: [] as number[],
      canFlipArms: false,
      armsFlipped: false,
      arc: [],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: [] as string[],
      called: null,
      targets: [] as TargetRole[],
    });
    await reply(plan(rac));
    const [modeMenu, ammoMenu] = [...play.section.querySelectorAll<HTMLSelectElement>("select.setting")];
    expect([...modeMenu!.options].map((o) => o.value)).toEqual(rac.modes);
    modeMenu!.value = "4-shot";
    modeMenu!.dispatchEvent(new Event("change"));
    expect(last()).toMatchObject({ type: "setMode", unitId: 10, weaponId: 3, mode: "4-shot" });
    await reply({ type: "ack", command: "setMode", sent: true, code: null, message: null });
    expect(last()).toMatchObject({ type: "planAttack", unitId: 10, targetId: 20 });
    await reply(plan({ ...rac, mode: "4-shot", heat: 4 }));
    expect(play.section.querySelector<HTMLSelectElement>("select.setting")!.value).toBe("4-shot");

    const ammo = [...play.section.querySelectorAll<HTMLSelectElement>("select.setting")][1]!;
    expect(ammoMenu).toBeDefined();
    ammo.value = "8";
    ammo.dispatchEvent(new Event("change"));
    expect(last()).toMatchObject({ type: "setAmmo", unitId: 10, weaponId: 3, ammoId: 8 });
    await reply({ type: "ack", command: "setAmmo", sent: true, code: null, message: null });
    expect(last().type).toBe("planAttack");
    await reply(plan({ ...rac, mode: "4-shot", ammoId: 8, jammed: true }));
    expect(play.section.querySelector(".jam")!.textContent).toBe(" jammed");
  });

  it("unjam (A4): offered when the envelope says so; sends the path with the unjam step", async () => {
    play.update(state("movement", [unit(10, 1)]));
    await reply({ type: "moveEnvelope", canUnjam: true, stances: [] as string[], clearable: [] as MineClearing[], unitId: 10, gear: "walk", maxMp: 6, hexes: [] });
    const unjam = [...play.section.querySelectorAll<HTMLButtonElement>(".actions button")].find((b) => b.textContent === "Unjam")!;
    expect(unjam).toBeDefined();
    unjam.click();
    expect(last()).toMatchObject({ type: "move", unitId: 10, steps: ["unjam_rac"] });
  });

  it("flipped arms go with the attack instead of a twist (A2)", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1), enemy]));
    play.click({ x: 5, y: 8 }, [enemy]);
    const weapon = { weaponId: 1, name: "AC/5", location: "RT", toHit: 6, toHitText: "6", reason: "", canFire: true, shotsLeft: 10, heat: 1, aimable: false, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    const plan = (armsFlipped: boolean) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId: 20,
      range: 3,
      weapons: [weapon],
      secondaryFacing: 0,
      twists: [5, 0, 1],
      canFlipArms: true,
      armsFlipped,
      arc: [],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: [] as string[],
      called: null,
      targets: [] as TargetRole[],
    });
    await reply(plan(false));
    [...play.section.querySelectorAll<HTMLButtonElement>(".torso button")].find((b) => b.textContent === "Flip arms")!.click();
    expect(last()).toMatchObject({ type: "planAttack", flipArms: true });
    expect(last()).not.toHaveProperty("twist");
    await reply(plan(true));
    expect(enter()).toMatchObject({ type: "fire", weaponIds: [1], flipArms: true });
  });

  it("split fire (M1, 0.9): hold a target, the next plan counts it, the engine's roles show, Fire sends all", async () => {
    const front = unit(20, 2, { name: "Marauder", pos: { x: 5, y: 8 } });
    const side = unit(30, 2, { name: "Shadow Hawk", pos: { x: 2, y: 5 } });
    play.update(state("firing", [unit(10, 1, { heat: 0, heatCapacity: 10 }), front, side]));
    const weapon = (weaponId: number, extra: Record<string, unknown> = {}) => ({
      weaponId,
      name: `Laser ${weaponId}`,
      location: "RA",
      toHit: 6,
      toHitText: "6",
      reason: "",
      canFire: true,
      shotsLeft: null,
      heat: 3,
      aimable: false,
      modes: [] as string[],
      mode: null,
      ammo: [],
      ammoId: null,
      jammed: false,
      ...extra,
    });
    const plan = (targetId: number, weapons: ReturnType<typeof weapon>[], targets: TargetRole[]) => ({
      type: "attackPlan" as const,
      unitId: 10,
      targetId,
      range: 3,
      weapons,
      secondaryFacing: 0,
      twists: [] as number[],
      canFlipArms: false,
      armsFlipped: false,
      arc: [],
      aimMode: "none",
      aimable: [] as string[],
      aimAt: null,
      calls: [] as string[],
      called: null,
      targets,
    });
    const primary = (targetId: number): TargetRole => ({ targetId, primary: true, modifier: 0, reason: null });
    const secondary = (targetId: number, modifier: number): TargetRole => ({ targetId, primary: false, modifier, reason: "secondary target modifier" });
    const text = (selector: string) => [...play.section.querySelectorAll(selector)].map((e) => e.textContent);

    play.click({ x: 5, y: 8 }, [front]);
    expect(last()).not.toHaveProperty("declared");
    await reply(plan(20, [weapon(1), weapon(2), weapon(3)], [primary(20)]));
    // One target: no role shown. Untick the third weapon, then hold the other two for the Marauder.
    expect(play.section.querySelector(".role")).toBeNull();
    const third = play.section.querySelectorAll<HTMLInputElement>("table.weapons input")[2]!;
    third.checked = false;
    third.dispatchEvent(new Event("change"));
    play.holdTarget();
    expect(play.step).toBe("held");
    expect(play.heldTargets).toEqual([20]);
    expect(text(".held")[0]).toContain("Marauder — 2 weapons");
    expect(done()).toMatchObject({ enabled: true, hint: "fire 2" });

    // The second target's plan counts the held attacks: the engine says the Marauder is primary, this one +1.
    play.click({ x: 2, y: 5 }, [side]);
    expect(last()).toMatchObject({ type: "planAttack", targetId: 30, declared: [{ targetId: 20, weaponIds: [1, 2] }] });
    await reply(plan(30, [weapon(1, { canFire: false }), weapon(2, { canFire: false }), weapon(3, { toHit: 7, toHitText: "7" })], [primary(20), secondary(30, 1)]));
    expect(text(".plan")[0]).toContain("secondary target +1");
    expect(text(".held")[0]).toContain("primary target");
    expect(play.chosenCount).toBe(3);
    expect(done()).toMatchObject({ enabled: true, hint: "fire 3" });
    // The heat projection counts the held weapons too.
    expect(play.section.querySelector(".heat-text")!.textContent).toContain("+ 9 planned");
    expect(text(".actions button")).toContain("Fire 3");

    // Esc takes back the current target first, keeping the held one; clicking a held target brings it back ticked.
    expect(play.cancel()).toBe(true);
    expect(play.step).toBe("held");
    play.click({ x: 5, y: 8 }, [front]);
    expect(last()).toMatchObject({ type: "planAttack", targetId: 20 });
    expect(last()).not.toHaveProperty("declared");
    await reply(plan(20, [weapon(1), weapon(2), weapon(3)], [primary(20)]));
    expect(play.heldTargets).toEqual([]);
    expect(play.chosenCount).toBe(2);
    play.holdTarget();
    play.click({ x: 2, y: 5 }, [side]);
    await reply(plan(30, [weapon(1, { canFire: false }), weapon(2, { canFire: false }), weapon(3, { toHit: 7, toHitText: "7" })], [primary(20), secondary(30, 1)]));

    // Fire sends everything in one declaration.
    expect(enter()).toMatchObject({ type: "fire", unitId: 10, targetId: 30, weaponIds: [3], declared: [{ targetId: 20, weaponIds: [1, 2] }] });
  });

  it("split fire: held weapons alone fire with Done; an older gateway (no roles) offers no + Target", async () => {
    const enemy = unit(20, 2, { pos: { x: 5, y: 8 } });
    play.update(state("firing", [unit(10, 1), enemy]));
    const weapon = { weaponId: 1, name: "Laser", location: "RA", toHit: 6, toHitText: "6", reason: "", canFire: true, shotsLeft: null, heat: 3, aimable: false, modes: [] as string[], mode: null, ammo: [], ammoId: null, jammed: false };
    const base = { type: "attackPlan" as const, unitId: 10, targetId: 20, range: 3, weapons: [weapon], secondaryFacing: 0, twists: [] as number[], canFlipArms: false, armsFlipped: false, arc: [], aimMode: "none", aimable: [] as string[], aimAt: null, calls: [] as string[], called: null };
    play.click({ x: 5, y: 8 }, [enemy]);
    // A 0.8 gateway's plan has no `targets`: holding would send a field it refuses, so it isn't offered.
    await reply(base as unknown as Parameters<typeof reply>[0]);
    expect([...play.section.querySelectorAll(".actions button")].map((b) => b.textContent)).not.toContain("+ Target");
    play.holdTarget();
    expect(play.heldTargets).toEqual([]);

    play.click({ x: 5, y: 8 }, [enemy]);
    await reply({ ...base, targets: [{ targetId: 20, primary: true, modifier: 0, reason: null }] });
    play.holdTarget();
    expect(play.step).toBe("held");
    expect(enter()).toMatchObject({ type: "fire", unitId: 10, weaponIds: [], declared: [{ targetId: 20, weaponIds: [1] }] });
    expect(last()).not.toHaveProperty("targetId");
  });

  it("minefields (M2, 0.9): the allotment, place and take back, density and setting, then Lay sends them", async () => {
    play.update(state("deploy_minefields", [unit(10, 1)]));
    expect(play.mode).toBe("minefields");
    expect(last()).toMatchObject({ type: "mineOptions" });
    expect(play.step).toBe("mine-pick");
    await reply({
      type: "mineAllotment",
      mines: [
        { type: "conventional", count: 2 },
        { type: "vibrabomb", count: 1 },
      ],
      densities: [30, 25, 20, 15, 10, 5],
      minSetting: 10,
      maxSetting: 200,
    });
    const labels = () => [...play.section.querySelectorAll(".mine-types button")].map((b) => b.textContent);
    expect(labels()).toEqual(["Conventional ×2", "Vibrabomb ×1"]);
    // The phase is the player's: no unit picker (found live: it said "None of your units can act right now").
    expect(play.section.textContent).not.toContain("None of your units");
    expect(done().enabled).toBe(false);
    expect(enter()).toBeNull();

    // Place one at the highest density, one at 20; the type's count goes down, then the next type is picked.
    expect(play.click({ x: 3, y: 3 }, [])).toBe(true);
    const density = play.section.querySelector<HTMLSelectElement>('select[aria-label="Minefield density"]')!;
    density.value = "20";
    density.dispatchEvent(new Event("change"));
    play.click({ x: 4, y: 4 }, []);
    expect(play.plantedMines).toEqual([
      { at: { x: 3, y: 3 }, type: "conventional", density: 30 },
      { at: { x: 4, y: 4 }, type: "conventional", density: 20 },
    ]);
    expect(labels()).toEqual(["Conventional ×0", "Vibrabomb ×1"]);
    expect(play.step).toBe("mines-placed");
    expect(done()).toMatchObject({ enabled: true, hint: "lay 2" });

    // A vibrabomb takes the weight that sets it off; clicking its hex again takes it back.
    const setting = play.section.querySelector<HTMLInputElement>('input[aria-label="Vibrabomb setting in tons"]')!;
    setting.value = "80";
    setting.dispatchEvent(new Event("change"));
    play.click({ x: 3, y: 3 }, []);
    expect(play.plantedMines.at(-1)).toEqual({ at: { x: 3, y: 3 }, type: "vibrabomb", density: 20, setting: 80 });
    play.click({ x: 3, y: 3 }, []);
    expect(play.plantedMines).toHaveLength(2);
    // None left of a type: a toast, nothing placed.
    play.setMineType("conventional");
    play.click({ x: 6, y: 6 }, []);
    expect(play.plantedMines).toHaveLength(2);
    // Esc takes the last one back.
    expect(play.cancel()).toBe(true);
    expect(play.plantedMines).toHaveLength(1);

    expect(enter()).toEqual({ type: "layMines", requestId: last().requestId, minefields: [{ at: { x: 3, y: 3 }, type: "conventional", density: 30 }] });
    await reply({ type: "ack", command: "layMines", sent: true, code: null, message: null });
    // Lay none skips the phase with an empty order.
    [...play.section.querySelectorAll<HTMLButtonElement>(".actions button")].find((b) => b.textContent === "Lay none")!.click();
    expect(last()).toMatchObject({ type: "layMines", minefields: [] });
  });

  it("clearing a minefield (M2, 0.9): offered by the envelope with its odds; Enter sends the clear step", async () => {
    play.update(state("movement", [unit(10, 1, { unitType: "Infantry" })]));
    expect(last().type).toBe("moveOptions");
    const envelope = {
      type: "moveEnvelope" as const,
      canUnjam: false,
      stances: [] as string[],
      clearable: [{ type: "conventional", density: 20, clearOn: 10, accidentOn: 5 }],
      unitId: 10,
      gear: "walk",
      maxMp: 1,
      hexes: [],
    };
    await reply(envelope);
    const clear = () => [...play.section.querySelectorAll<HTMLButtonElement>(".actions button")].find((b) => b.textContent === "Clear conventional minefield");
    clear()!.click();
    expect(play.step).toBe("clear-mine");
    expect(play.section.querySelector(".plan")!.textContent).toBe(
      "Clear the conventional minefield here (density 20): cleared on 10+, set off on 5 or less.",
    );
    expect(done()).toMatchObject({ enabled: true, hint: "clear" });
    // Esc goes back to moving.
    expect(play.cancel()).toBe(true);
    expect(play.step).not.toBe("clear-mine");
    await reply(envelope);
    clear()!.click();
    expect(enter()).toMatchObject({ type: "move", unitId: 10, clearMinefield: "conventional" });
    expect(last()).not.toHaveProperty("to");
  });

  it("report phases: Done is Enter, and a pass phase passes", async () => {
    play.update({ ...state("end_report", [unit(10, 1)]), activePlayerId: undefined } as StateFrame);
    expect(play.mode).toBe("acknowledge");
    expect(done().enabled).toBe(true);
    expect(enter()).toMatchObject({ type: "done" });
    await reply({ type: "ack", command: "done", sent: true, code: null, message: null });

    play.update(state("targeting", [unit(10, 1)]));
    expect(play.step).toBe("pass");
    expect(done().enabled).toBe(true);
    expect(enter()).toMatchObject({ type: "pass", unitId: 10 });
  });
});
