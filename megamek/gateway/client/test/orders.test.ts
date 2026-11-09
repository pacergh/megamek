// MegaMek web client - order mode, request correlation and plan drawing tests. GPLv3, part of MegaMek.
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { neighbor } from "../src/hex";
import { actorsFor, facingTowards, hexDistance, ordersFor, rotate } from "../src/play/orders";
import { pathPoints } from "../src/play/overlayLayer";
import { Latest, Requests } from "../src/play/requests";
import type { MovePlanFrame, PlayerView, StateFrame, UnitView } from "../src/protocol";

const player = (id: number, name: string, done = false, ghost = false): PlayerView => ({
  id,
  name,
  team: id,
  colour: "red",
  bot: false,
  observer: false,
  ghost,
  done,
});

const unit = (id: number, ownerId: number, extra: Partial<UnitView> = {}): UnitView => ({
  id,
  name: `Unit ${id}`,
  chassis: "Unit",
  model: String(id),
  unitType: "Mek",
  ownerId,
  owner: null,
  pos: { x: 1, y: 1 },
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

const state = (phase: string, activePlayerId: number | undefined, players: PlayerView[], units: UnitView[]): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq: 1,
  gameId: "g",
  phase,
  round: 1,
  ...(activePlayerId !== undefined ? { activePlayerId } : {}),
  boardRevision: 1,
  boards: [{ id: 0, name: "b", width: 16, height: 17 }],
  players,
  units,
  attacks: [],
  log: [],
});

describe("ordersFor", () => {
  const players = [player(1, "Red"), player(2, "Blue")];
  const units = [unit(101, 1), unit(102, 1, { done: true }), unit(103, 1, { destroyed: true }), unit(201, 2)];

  it("spectators get no orders", () => {
    expect(ordersFor(state("movement", 1, players, units), null).mode).toBe("spectating");
  });

  it("my turn in a turn phase: the phase's mode and my units that have not acted", () => {
    const o = ordersFor(state("movement", 1, players, units), 1);
    expect(o.mode).toBe("movement");
    expect(o.headline).toBe("Your turn — movement");
    expect(o.actors).toEqual([101]);
    expect(ordersFor(state("firing", 1, players, units), 1).mode).toBe("firing");
    expect(ordersFor(state("pre_firing", 1, players, units), 1).mode).toBe("pass");
  });

  it("someone else's turn: waiting, naming them", () => {
    const o = ordersFor(state("movement", 2, players, units), 1);
    expect(o.mode).toBe("waiting");
    expect(o.headline).toContain("waiting for Blue");
  });

  it("report phases ask for Done until the engine says I am done, then wait for the others", () => {
    expect(ordersFor(state("firing_report", undefined, players, units), 1).mode).toBe("acknowledge");
    const after = ordersFor(state("firing_report", undefined, [player(1, "Red", true), player(2, "Blue")], units), 1);
    expect(after.mode).toBe("waiting");
    expect(after.headline).toContain("waiting for Blue");
  });

  it("the minefield deployment phase (0.9): my turn lays minefields, no unit acts; theirs is waited for", () => {
    const mine = ordersFor(state("deploy_minefields", 1, players, units), 1);
    expect(mine).toEqual({ mode: "minefields", headline: "Your turn — lay minefields", actors: [] });
    const theirs = ordersFor(state("deploy_minefields", 2, players, units), 1);
    expect(theirs.mode).toBe("waiting");
    expect(theirs.headline).toBe("deploy minefields — waiting for Blue");
  });

  it("walk-on units can move; deployment lists only undeployed units", () => {
    const walkOn = unit(104, 1, { pos: null, deployed: false });
    const s = state("movement", 1, players, [...units, walkOn]);
    expect(actorsFor("movement", s, 1)).toEqual([101, 104]);
    expect(actorsFor("deployment", s, 1)).toEqual([104]);
    expect(actorsFor("firing", s, 1)).toEqual([101]);
  });
});

describe("geometry helpers", () => {
  it("hexDistance agrees with MegaMek's neighbours", () => {
    for (const [x, y] of [
      [4, 4],
      [5, 4],
      [0, 0],
      [7, 9],
    ] as const) {
      for (let d = 0; d < 6; d++) {
        const n = neighbor(x, y, d);
        expect(hexDistance({ x, y }, n)).toBe(1);
        expect(hexDistance({ x, y }, neighbor(n.x, n.y, d))).toBe(2);
      }
      expect(hexDistance({ x, y }, { x, y })).toBe(0);
    }
  });

  it("facingTowards points at the target, rotate wraps", () => {
    expect(facingTowards({ x: 5, y: 10 }, { x: 5, y: 2 })).toBe(0);
    expect(facingTowards({ x: 5, y: 2 }, { x: 5, y: 10 })).toBe(3);
    expect(facingTowards({ x: 2, y: 5 }, neighbor(2, 5, 2))).toBe(2);
    expect(rotate(5, 1)).toBe(0);
    expect(rotate(0, -1)).toBe(5);
  });
});

describe("pathPoints", () => {
  it("one point per hex visited; turns in place merge; illegal steps carry over", () => {
    const plan: MovePlanFrame = {
      type: "movePlan",
      requestId: null,
      maxMp: 6,
      rolls: [],
      attack: null,
      unitId: 1,
      gear: "walk",
      legal: false,
      mpUsed: 3,
      moveType: "run",
      end: { x: 1, y: 3 },
      facing: 1,
      steps: [
        { x: 1, y: 1, facing: 1, step: "turn_right", mpUsed: 1, moveType: "walk", legal: true },
        { x: 1, y: 2, facing: 1, step: "forwards", mpUsed: 2, moveType: "walk", legal: true },
        { x: 1, y: 3, facing: 1, step: "forwards", mpUsed: 3, moveType: "illegal", legal: false },
      ],
    };
    const points = pathPoints(plan);
    expect(points.map((p) => [p.legal, p.mp])).toEqual([
      [true, 1],
      [true, 2],
      [false, 3],
    ]);
  });
});

describe("Requests", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("resolves replies by requestId and ignores strangers", async () => {
    const sent: { requestId?: string }[] = [];
    const r = new Requests((req) => (sent.push(req), true), 1000, "t-");
    const p = r.request({ type: "done" });
    expect(sent[0]!.requestId).toBe("t-1");
    expect(r.receive({ type: "ack", requestId: "other", command: "done", sent: true, code: null, message: null })).toBe(false);
    expect(r.receive({ type: "ack", requestId: "t-1", command: "done", sent: true, code: null, message: null })).toBe(true);
    await expect(p).resolves.toMatchObject({ sent: true });
    expect(r.size).toBe(0);
  });

  it("times out, fails offline, and cancels", async () => {
    const r = new Requests(() => true, 1000, "t-");
    const timedOut = r.request({ type: "done" });
    vi.advanceTimersByTime(1001);
    await expect(timedOut).rejects.toMatchObject({ code: "timeout" });
    await expect(new Requests(() => false).request({ type: "done" })).rejects.toMatchObject({ code: "offline" });
    const cancelled = r.request({ type: "done" });
    r.cancelAll("bye");
    await expect(cancelled).rejects.toMatchObject({ code: "cancelled" });
  });

  it("Latest drops superseded replies", async () => {
    const latest = new Latest();
    let release1!: (v: number) => void;
    const first = latest.run(() => new Promise<number>((res) => (release1 = res)));
    const second = latest.run(() => Promise.resolve(2));
    release1(1);
    await expect(first).resolves.toBeNull();
    await expect(second).resolves.toBe(2);
  });
});
