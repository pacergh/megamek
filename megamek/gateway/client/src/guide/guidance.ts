// MegaMek web client - the guidance strip's copy: what to do right now, from the phase, whose turn it is and this
// connection's role. Pure, so every state -> message mapping is tested. GPLv3, part of MegaMek.
//
// All the strip's wording is in GUIDE_TEXT (markup: [Key], **bold**, {var}; see markup.ts). The state behind it is
// what the client already has: the live state frame (phase, acting player, done flags, victory), the seat, the order
// mode from orders.ts and the controller's planning step. Nothing here decides a rule.
import { parse, type Segment } from "./markup";
import { ACTING_MODES, TURN_PHASES, phaseName, type OrderMode, type PlanStep } from "../play/orders";
import { turnOutlook } from "../readout/turns";
import type { StateFrame, UnitView } from "../protocol";

export const GUIDE_TEXT = {
  connecting: "Connecting to the game server…",
  offline: "Connection lost — reconnecting. Your seat is kept for a couple of minutes, so you'll carry on where you left off.",
  loading: "Waiting for the game state…",
  spectatorsOff: "Spectating is off on this server — choose your side in **Play as** to join the game.",
  watching: "You're watching. Use the slider to replay.",
  watchingSeats: "You're watching. Use the slider to replay, or choose a side in **Play as** to play.",
  lobby: "In the lobby — waiting for the game to start.",
  lobbyReady: "In the lobby — press **Done** ([Enter]) when you're ready to start.",
  replay: "Replay: {frame}. The live game carries on — press [L] or **Live** to return.",
  replayMyTurn: "Replay: {frame}. It's your turn in the live game — press [L] to return.",
  conceded: "You conceded — the game ends in a moment.",
  victory: "{result}.",
  victoryWon: "{result} — you won!",
  victoryLost: "{result} — you lost.",
  leaveBack: "Use **{back}** to return.",
  leaveDone: "**Done** closes the results; **Leave game** gives your seat back.",
  leaveSeat: "**Leave game** gives your seat back.",
  leaveWatch: "Close the tab when you're finished, or stay for the next game.",
  turn: {
    deployment: {
      "pick-unit": "Deployment — choose the unit to place with its button in **Orders**.",
      "pick-hex": "Place your {kind} — click a highlighted hex in your deployment zone, press [R] to turn it, [Enter] to confirm.",
      placed: "Turn {unit} with [R] / [Shift+R], then [Enter] or **Done** to deploy. [Esc] picks another hex.",
    },
    movement: {
      "pick-unit": "Movement — choose a unit to move: click it on the board (dashed ring) or its button in **Orders**.",
      // Walk-on: under the core rules units enter during the first movement phase, so this is "deployment" too.
      "pick-entry": "Place your {kind} — click a highlighted hex in your deployment zone, press [R] to turn it, [Enter] to confirm.",
      "entry-placed":
        "Turn {unit} with [R] / [Shift+R], then [Enter] or **Done** to enter there and stop — or click a coloured hex to move on in. [Esc] picks another hex.",
      "pick-destination":
        "Move {unit} — hover a coloured hex to see the path (green walk, yellow run, blue jump) and click to plan it, or step with [W] / [S] and [R]. Not moving? **Stand still**.",
      planning: "Working out the path…",
      planned: "Path planned. Click the hex again or press [R] to turn, then [Enter] or **Done** to move. [Esc] drops the plan.",
      "planned-illegal": "The engine can't make that move (the red part) — pick another hex or gear, or [Esc] to drop the plan.",
      stepped:
        "Stepping: [W] forward, [S] back, [R] / [Shift+R] turn, [Backspace] takes a step back — or click a coloured hex to go on from here. [Enter] or **Done** moves.",
      "stepped-illegal": "The engine can't take that step (the red part) — [Backspace] to take it back.",
      "melee-target": "Charge or death from above with {unit}: click an enemy that has finished moving. [Esc] goes back to moving.",
      "melee-planned": "The engine's odds and damage are in Orders — [Enter] or **Done** moves and declares the attack. [Esc] cancels.",
      "melee-illegal": "The engine says that attack can't be made (the reason is in Orders) — click another enemy, or [Esc].",
      "clear-mine":
        "Clearing the minefield where {unit} stands — the odds are in Orders. [Enter] or **Done** spends the turn on it; [Esc] goes back to moving.",
    },
    firing: {
      "pick-unit": "Firing — choose a unit to fire: click it on the board or its button in **Orders**.",
      "pick-target": "Fire with {unit} — click an enemy to see your to-hit numbers. Not firing? **No attack**.",
      aim: "Tick the weapons to fire, then [Enter] or **Done** — or [T] to hold them and fire at another enemy too. **Twist** the torso to bring others to bear; [Esc] picks another target.",
      "aim-none": "Tick at least one weapon — or, if nothing can hit, **No attack**. [Esc] picks another target.",
      held:
        "Weapons held — click another enemy to split your fire (secondary targets are harder to hit; Orders shows the engine's modifier), or [Enter] / **Done** to fire everything held. [Esc] takes the last target back.",
    },
    physical: {
      "pick-unit": "Physical attacks — choose a unit: click it on the board or its button in **Orders**.",
      "pick-target": "Physical attack with {unit} — click an adjacent enemy to punch, kick or push it. Not attacking? **No attack**.",
      aim: "Choose the attack, then [Enter] or **Done**. [Esc] picks another target.",
      "aim-none": "No physical attack can reach that target — [Esc] to pick another, or **No attack**.",
    },
    minefields: {
      "pick-unit":
        "Lay your minefields — choose a type and density in **Orders**, then click hexes to place them (click one again to take it back). Opponents don't see them until one is found or set off. **Lay none** skips.",
      "mine-pick":
        "Lay your minefields — choose a type and density in **Orders**, then click hexes to place them (click one again to take it back). Opponents don't see them until one is found or set off. **Lay none** skips.",
      "mines-placed": "Place the rest, or press [Enter] or **Done** to lay these minefields. [Esc] takes the last one back.",
    },
    pass: "Your turn in the {phase} phase. The web client has no orders for it yet — press [Enter] or **Done** to pass.",
    sending: "Order sent — waiting for the server to carry it out…",
    noActors: "None of your units can take orders right now — the server moves on by itself.",
  },
  /** Report phases (the seat acknowledges with Done), by phase; `default` for the rest. */
  report: {
    initiative_report: "Initiative rolled — the log shows who moves first. Press **Done** ([Enter]) when you've read it.",
    movement_report: "Movement is over — check where everyone ended up, then **Done** ([Enter]).",
    firing_report: "Weapon fire resolved — hits and damage are in the log and on the board. **Done** ([Enter]) to go on.",
    physical_report: "Physical attacks resolved — see the log. **Done** ([Enter]) to go on.",
    end_report: "End of the round — heat and damage are applied (see the log). **Done** ([Enter]) starts the next round.",
    default: "{Phase} — read the report in the log, then press **Done** ([Enter]).",
  } as Record<string, string>,
  /** 0.8 turn order, after the instruction (from the engine's turn list). */
  order: {
    unitsLeft: "{n} of your units still to {action} this phase.",
    lastUnit: "Your last unit to {action} this phase.",
    youNext: "You {action} next.",
    youAfter: "You {action} after **{player}**.",
    noMore: "Your units are done for this phase.",
  },
  waitingTurn: "Waiting for **{player}** to {action}…",
  waitingNextTurn: "{Phase} — waiting for the next turn…",
  waitingDone: "Waiting for **{players}** to press Done…",
  waitingServer: "{Phase} — waiting for the server…",
} as const;

/** What the acting player is doing, for "Waiting for X to …"; other turn phases read "finish the <phase>". */
export const PHASE_ACTION: Readonly<Record<string, string>> = {
  deploy_minefields: "lay minefields",
  deployment: "deploy",
  movement: "move",
  firing: "fire",
  physical: "make a physical attack",
  targeting: "declare artillery",
  offboard: "fire off-board weapons",
};

export type Tone = "act" | "wait" | "watch" | "replay" | "over" | "alert";

export interface Guidance {
  tone: Tone;
  /** The short chip before the sentence: "Your turn", "Waiting", ... */
  label: string;
  segments: Segment[];
  /** A second, quieter line: the turn order (0.8 gateways). */
  detail?: Segment[];
}

export interface GuideInput {
  connection: "connecting" | "open" | "closed";
  /** The live state frame (the one the Orders panel follows), null before the first. */
  state: StateFrame | null;
  /** This connection's seat, null when spectating. */
  playerId: number | null;
  mode: OrderMode;
  step: PlanStep;
  /** The unit the seat is giving orders to. */
  unit: Pick<UnitView, "name" | "unitType"> | null;
  /** The replayed frame's label while scrubbing back ("R2 · movement"), else null. */
  replay: string | null;
  /** hello: the server has a spectator feed; some seat can be taken. */
  spectators: boolean;
  openSeats: boolean;
  conceded: boolean;
  /** "Victory — …" (victory.ts; it needs the players seen earlier in the game). */
  victory: string;
  /** The launcher link's text ("← Back to …") when the page was opened with ?return=, else null. */
  back: string | null;
}

const cap = (s: string) => s.charAt(0).toUpperCase() + s.slice(1);
const space: Segment = { kind: "text", text: " " };

export function unitKind(unitType: string | undefined): string {
  return unitType === "Mek" ? "'Mech" : "unit";
}

export function guidanceFor(input: GuideInput): Guidance {
  const g = guidanceLine(input);
  const detail = orderDetail(input, g.tone);
  return detail ? { ...g, detail } : g;
}

/** "2 of your units still to move this phase." / "You move after Princess." — only in turn phases, seated, live. */
function orderDetail(input: GuideInput, tone: Tone): Segment[] | null {
  const { state, playerId } = input;
  if (!state || playerId === null || input.replay !== null || (tone !== "act" && tone !== "wait")) return null;
  const outlook = turnOutlook(state, playerId);
  if (!outlook) return null;
  const action = PHASE_ACTION[state.phase] ?? `act in the ${phaseName(state.phase)}`;
  const o = GUIDE_TEXT.order;
  // Minefield turns are the player's, not a unit's: nothing to count while laying them.
  if (outlook.current) {
    if (state.phase === "deploy_minefields") return null;
    return parse(outlook.mineLeft > 1 ? o.unitsLeft : o.lastUnit, { n: String(outlook.mineLeft), action });
  }
  if (outlook.mineLeft === 0) return parse(o.noMore);
  if (outlook.next) return parse(o.youNext, { action });
  if (outlook.after) return parse(o.youAfter, { action, player: outlook.after.name });
  return null;
}

function guidanceLine(input: GuideInput): Guidance {
  const { state, playerId, mode } = input;
  const g = (tone: Tone, label: string, template: string, vars: Record<string, string> = {}): Guidance => ({
    tone,
    label,
    segments: parse(template, vars),
  });
  if (input.connection === "closed") return g("alert", "Offline", GUIDE_TEXT.offline);
  if (input.connection === "connecting") return g("alert", "Connecting", GUIDE_TEXT.connecting);
  if (!state) {
    return playerId === null && !input.spectators
      ? g("watch", "Join", GUIDE_TEXT.spectatorsOff)
      : g("wait", "Loading", GUIDE_TEXT.loading);
  }
  const phase = phaseName(state.phase);
  const vars = { phase, Phase: cap(phase) };
  const seated = playerId !== null;

  if (state.phase === "victory" || (input.conceded && seated)) {
    const me = state.players.find((p) => p.id === playerId);
    const v = state.victory;
    let head: Segment[];
    if (state.phase !== "victory") head = parse(GUIDE_TEXT.conceded);
    else {
      const won = !!v && !v.draw && !!me && (v.playerId === me.id || (v.playerId === null && v.teamId !== null && v.teamId === me.team));
      const template = !seated || !v || v.draw ? GUIDE_TEXT.victory : won ? GUIDE_TEXT.victoryWon : GUIDE_TEXT.victoryLost;
      head = parse(template, { result: input.victory });
    }
    const leave = input.back
      ? parse(GUIDE_TEXT.leaveBack, { back: input.back })
      : !seated
        ? parse(GUIDE_TEXT.leaveWatch)
        : parse(mode === "acknowledge" ? GUIDE_TEXT.leaveDone : GUIDE_TEXT.leaveSeat);
    return { tone: "over", label: "Game over", segments: [...head, space, ...leave] };
  }

  const myTurn = ACTING_MODES.has(mode) || mode === "acknowledge";
  if (input.replay !== null) {
    return g("replay", myTurn ? "Your turn" : "Replay", myTurn ? GUIDE_TEXT.replayMyTurn : GUIDE_TEXT.replay, { frame: input.replay });
  }

  if (!seated) {
    if (state.phase === "lounge") return g("watch", "Watching", GUIDE_TEXT.lobby);
    return g("watch", "Watching", input.openSeats ? GUIDE_TEXT.watchingSeats : GUIDE_TEXT.watching);
  }

  if (ACTING_MODES.has(mode)) {
    const unit = input.unit;
    const turnVars = { ...vars, unit: unit?.name ?? "your unit", kind: unitKind(unit?.unitType) };
    const turn = GUIDE_TEXT.turn;
    if (input.step === "sending") return g("act", "Your turn", turn.sending);
    if (input.step === "no-actors") return g("act", "Your turn", turn.noActors);
    if (mode === "pass") return g("act", "Your turn", turn.pass, turnVars);
    const byStep: Readonly<Record<string, string>> = turn[mode as "deployment" | "movement" | "firing" | "physical" | "minefields"];
    const template = byStep[input.step] ?? byStep["pick-unit"]!;
    return g("act", "Your turn", template, turnVars);
  }

  if (mode === "acknowledge") {
    if (state.phase === "lounge") return g("act", "Press Done", GUIDE_TEXT.lobbyReady);
    return g("act", "Press Done", GUIDE_TEXT.report[state.phase] ?? GUIDE_TEXT.report.default!, vars);
  }

  // Waiting: someone else's turn, or everyone else still reading the report.
  if (TURN_PHASES.has(state.phase)) {
    const acting = state.players.find((p) => p.id === state.activePlayerId);
    if (!acting) return g("wait", "Waiting", GUIDE_TEXT.waitingNextTurn, vars);
    return g("wait", "Waiting", GUIDE_TEXT.waitingTurn, {
      player: `${acting.name}${acting.bot ? " (bot)" : ""}`,
      action: PHASE_ACTION[state.phase] ?? `finish the ${phase}`,
    });
  }
  const notDone = state.players.filter((p) => !p.done && !p.ghost && !p.observer).map((p) => p.name);
  if (!notDone.length) return g("wait", "Waiting", GUIDE_TEXT.waitingServer, vars);
  return g("wait", "Waiting", GUIDE_TEXT.waitingDone, { players: notDone.join(", ") });
}
