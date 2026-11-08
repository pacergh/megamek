// MegaMek web client - the victory banner text. GPLv3, part of MegaMek.
import type { PlayerView, StateFrame } from "./protocol";

/** Players seen during the current game, so a winner who already left (bots disconnect at victory) keeps a name. */
export class KnownPlayers {
  private readonly byId = new Map<number, PlayerView>();
  private gameId = "";

  remember(state: StateFrame): void {
    if (state.gameId !== this.gameId) {
      this.byId.clear();
      this.gameId = state.gameId;
    }
    for (const p of state.players) this.byId.set(p.id, p);
  }

  get all(): ReadonlyMap<number, PlayerView> {
    return this.byId;
  }
}

/** "Victory — <winners> (team N)", naming winners from the frame, else from players seen earlier in the game. */
export function victoryText(state: StateFrame, known: ReadonlyMap<number, PlayerView>): string {
  const v = state.victory;
  if (!v) return "Game over";
  if (v.draw) return "Game over — draw";
  let names = v.winners;
  if (!names.length) {
    names = [...known.values()]
      .filter((p) => (v.playerId !== null ? p.id === v.playerId : v.teamId !== null && p.team === v.teamId))
      .map((p) => p.name);
  }
  const who = names.length ? names.join(", ") : v.playerId !== null ? `player #${v.playerId}` : `team ${v.teamId}`;
  return `Victory — ${who}${v.teamId !== null ? ` (team ${v.teamId})` : ""}`;
}
