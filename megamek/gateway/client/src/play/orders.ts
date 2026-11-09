// MegaMek web client - what a seated player can do right now. Pure functions over the state frame, so they are
// easy to test. GPLv3, part of MegaMek.
//
// None of this decides a rule: whose turn it is and what is done/deployed come from the engine via the state frame.
// It only chooses which controls to show; every order is validated by the server.
import { facingVector, hexCenter } from "../hex";
import type { Position, StateFrame, UnitView } from "../protocol";

export type OrderMode =
  | "spectating"
  | "waiting"
  | "acknowledge"
  | "deployment"
  | "movement"
  | "firing"
  | "physical"
  /** 0.9: the minefield deployment phase — this player lays its minefields (no unit acts). */
  | "minefields"
  | "pass";

/** Modes in which it is this seat's turn to give one of its units an order. */
export const ACTING_MODES: ReadonlySet<OrderMode> = new Set<OrderMode>(["movement", "firing", "physical", "deployment", "minefields", "pass"]);

/**
 * How far the seat has got with the order it is giving: the controller's own planning state (which unit, which hex,
 * which target), never a rule. The guidance strip and the Done button read it.
 */
export type PlanStep =
  | "none"
  | "sending"
  | "no-actors"
  | "pick-unit"
  | "pick-hex"
  | "placed"
  | "pick-entry"
  | "entry-placed"
  | "pick-destination"
  | "planning"
  | "planned"
  | "planned-illegal"
  | "stepped"
  | "stepped-illegal"
  | "melee-target"
  | "melee-planned"
  | "melee-illegal"
  | "pick-target"
  | "aim"
  | "aim-none"
  /** Firing (0.9): weapons are held at one or more targets; another may be picked, or Fire sends them. */
  | "held"
  /** Minefield deployment (0.9): nothing placed yet / some minefields placed, not sent. */
  | "mine-pick"
  | "mines-placed"
  /** Movement (0.9): clearing the minefield where the unit stands, waiting for the go-ahead. */
  | "clear-mine"
  | "pass";

/** Phases played in turns, one player (or unit) at a time; the rest end when every player is done. */
export const TURN_PHASES = new Set([
  "deploy_minefields",
  "deployment",
  "movement",
  "firing",
  "physical",
  "targeting",
  "offboard",
  "premovement",
  "pre_firing",
  "pre_end_declarations",
  "infantry_vs_infantry_combat",
]);

export interface Orders {
  mode: OrderMode;
  headline: string;
  /** My units that can take orders in this mode (by id). */
  actors: number[];
}

export function phaseName(phase: string): string {
  return phase.replace(/_/g, " ");
}

/** Units the seat may give orders to in this mode, as far as the state shows (the server has the last word). */
export function actorsFor(mode: OrderMode, state: StateFrame, playerId: number): number[] {
  const mine = state.units.filter((u) => u.ownerId === playerId && !u.removed && !u.destroyed && !u.doomed);
  const ready = (u: UnitView) => !u.done;
  switch (mode) {
    case "movement":
      return mine.filter((u) => ready(u) && (u.deployed || u.pos === null)).map((u) => u.id);
    case "deployment":
      return mine.filter((u) => ready(u) && !u.deployed).map((u) => u.id);
    case "firing":
    case "physical":
    case "pass":
      return mine.filter((u) => ready(u) && u.deployed).map((u) => u.id);
    default:
      return [];
  }
}

export function ordersFor(state: StateFrame | null, playerId: number | null): Orders {
  if (playerId === null) return { mode: "spectating", headline: "Spectating", actors: [] };
  if (!state) return { mode: "waiting", headline: "Waiting for the game state…", actors: [] };
  const me = state.players.find((p) => p.id === playerId);
  const phase = state.phase;
  if (TURN_PHASES.has(phase)) {
    if (state.activePlayerId === playerId) {
      if (phase === "deploy_minefields") return { mode: "minefields", headline: "Your turn — lay minefields", actors: [] };
      const mode: OrderMode =
        phase === "deployment" || phase === "movement" || phase === "firing" || phase === "physical" ? phase : "pass";
      return { mode, headline: `Your turn — ${phaseName(phase)}`, actors: actorsFor(mode, state, playerId) };
    }
    const acting = state.players.find((p) => p.id === state.activePlayerId);
    return {
      mode: "waiting",
      headline: acting ? `${phaseName(phase)} — waiting for ${acting.name}` : `${phaseName(phase)}`,
      actors: [],
    };
  }
  if (me && !me.done) {
    const what =
      phase === "lounge" ? "Ready to start?" : phase === "victory" ? "Game over — Done to leave the results" : `${phaseName(phase)} — Done when you have read it`;
    return { mode: "acknowledge", headline: what, actors: [] };
  }
  const waitingFor = state.players.filter((p) => !p.done && !p.ghost && !p.observer).map((p) => p.name);
  return {
    mode: "waiting",
    headline: `${phaseName(phase)}${waitingFor.length ? ` — waiting for ${waitingFor.join(", ")}` : ""}`,
    actors: [],
  };
}

/** The facing (0-5) from a hex that points most nearly at a board point (e.g. a deploying unit faces the middle). */
export function facingTowards(from: Position, to: Position): number {
  const a = hexCenter(from.x, from.y);
  const b = hexCenter(to.x, to.y);
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  if (dx === 0 && dy === 0) return 0;
  let best = 0;
  let bestDot = -Infinity;
  for (let f = 0; f < 6; f++) {
    const v = facingVector(f);
    const dot = v.x * dx + v.y * dy;
    if (dot > bestDot) {
      bestDot = dot;
      best = f;
    }
  }
  return best;
}

/** Hex distance on MegaMek's offset grid (even-q columns converted to cube coordinates). */
export function hexDistance(a: Position, b: Position): number {
  const cube = (p: Position) => {
    const x = p.x;
    const z = p.y - (p.x - (p.x & 1)) / 2;
    return { x, z, y: -x - z };
  };
  const ca = cube(a);
  const cb = cube(b);
  return Math.max(Math.abs(ca.x - cb.x), Math.abs(ca.y - cb.y), Math.abs(ca.z - cb.z));
}

export function rotate(facing: number, by: number): number {
  return (((facing + by) % 6) + 6) % 6;
}
