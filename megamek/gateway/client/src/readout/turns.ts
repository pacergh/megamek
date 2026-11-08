// MegaMek web client - turn order and initiative (protocol 0.8): who won initiative, the phase's turn list, and what
// that means for this seat. Pure, read from the state frame's `turns` / `turnIndex` / `initiative` — the engine's
// own turn list and rolls; nothing is predicted. GPLv3, part of MegaMek.
import { TURN_PHASES } from "../play/orders";
import type { InitiativeView, PlayerView, StateFrame } from "../protocol";

export interface TurnOutlook {
  /** My turns still to come in this phase, the current one included. */
  mineLeft: number;
  /** The current turn is mine. */
  current: boolean;
  /** The player whose turn comes right before my next one (null when my next turn is the current or the next). */
  after: PlayerView | null;
  /** My next turn is the one after the current. */
  next: boolean;
}

/** What the turn list means for a seat, during a turn phase; null without a list (older gateway) or outside turns. */
export function turnOutlook(state: StateFrame, playerId: number): TurnOutlook | null {
  const turns = state.turns;
  const index = state.turnIndex;
  if (!turns?.length || index === undefined || !TURN_PHASES.has(state.phase) || index >= turns.length) return null;
  const rest = turns.slice(index);
  const mineLeft = rest.filter((t) => t.playerId === playerId).length;
  const current = rest[0]?.playerId === playerId;
  const nextMine = rest.findIndex((t, i) => i > 0 && t.playerId === playerId);
  const next = nextMine === 1;
  const before = nextMine > 1 ? rest[nextMine - 1] : undefined;
  return {
    mineLeft,
    current,
    next,
    after: before ? (state.players.find((p) => p.id === before.playerId) ?? null) : null,
  };
}

/** Who rolled: a team's players, joined, or (individual initiative) the unit and its owner. */
export function teamName(team: InitiativeView, players: readonly PlayerView[], units: StateFrame["units"] = []): string {
  const names = team.playerIds.map((id) => players.find((p) => p.id === id)?.name).filter((n): n is string => !!n);
  const owners = names.length ? names.join(" & ") : `Team ${team.teamId}`;
  if (team.unitId === null) return owners;
  const unit = units.find((u) => u.id === team.unitId);
  return unit ? `${unit.name} (${owners})` : owners;
}

/**
 * "Blackhearts won initiative (11 vs 7) — Starlight Racers moves first." The highest roll wins; the engine gives turns
 * to the lowest roll first. Null before any roll.
 */
export function initiativeSummary(state: StateFrame): string | null {
  const teams = state.initiative ?? [];
  if (teams.length < 2) return null;
  const winner = teams[0]!;
  const loser = teams[teams.length - 1]!;
  // Tie-breaks append rolls: the deciding one is the first where the teams differ.
  const longest = Math.max(...teams.map((t) => t.rolls.length));
  let decisive = 0;
  while (decisive < longest - 1 && teams.every((t) => t.rolls[decisive] === teams[0]!.rolls[decisive])) decisive++;
  const rolls = teams.map((t) => t.rolls[decisive] ?? "?").join(" vs ");
  const tied = teams.filter((t) => t.rank === 1).length > 1;
  if (tied) return `Initiative tied (${rolls}).`;
  return `${teamName(winner, state.players, state.units)} won initiative (${rolls}) — ${teamName(loser, state.players, state.units)} moves first.`;
}

/** Initiative of one player's team this round, if rolled. */
export function initiativeOf(state: StateFrame, playerId: number): InitiativeView | undefined {
  return state.initiative?.find((t) => t.playerIds.includes(playerId));
}
