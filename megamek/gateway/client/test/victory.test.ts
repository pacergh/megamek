// MegaMek web client - victory banner tests. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import type { PlayerView, StateFrame, VictoryView } from "../src/protocol";
import { KnownPlayers, victoryText } from "../src/victory";

const player = (id: number, name: string, team: number): PlayerView => ({
  id,
  name,
  team,
  colour: "red",
  bot: true,
  observer: false,
  ghost: false,
  done: false,
});

const frame = (gameId: string, players: PlayerView[], victory?: VictoryView): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq: 1,
  gameId,
  phase: victory ? "victory" : "movement",
  round: 5,
  boardRevision: 1,
  boards: [],
  players,
  units: [],
  attacks: [],
  log: [],
  ...(victory ? { victory } : {}),
});

describe("victoryText", () => {
  it("names the winners the frame names", () => {
    const v = { draw: false, playerId: null, teamId: 2, winners: ["Red Team"] };
    expect(victoryText(frame("g", [], v), new Map())).toBe("Victory — Red Team (team 2)");
  });

  it("names a winning team that already left from players seen earlier in the same game", () => {
    const known = new KnownPlayers();
    known.remember(frame("g", [player(1, "Red Team", 2), player(2, "Blue Team", 3)]));
    const v = { draw: false, playerId: null, teamId: 3, winners: [] };
    expect(victoryText(frame("g", [player(1, "Red Team", 2)], v), known.all)).toBe("Victory — Blue Team (team 3)");
    known.remember(frame("other", []));
    expect(victoryText(frame("other", [], v), known.all)).toBe("Victory — team 3 (team 3)");
  });

  it("draws and solo winners", () => {
    expect(victoryText(frame("g", [], { draw: true, playerId: null, teamId: null, winners: [] }), new Map())).toBe(
      "Game over — draw",
    );
    expect(victoryText(frame("g", [], { draw: false, playerId: 4, teamId: null, winners: [] }), new Map())).toBe(
      "Victory — player #4",
    );
  });
});
