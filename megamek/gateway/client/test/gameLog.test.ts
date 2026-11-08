// MegaMek spectator client - game log accumulation tests. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { GameLog, lineKind } from "../src/gameLog";
import type { StateFrame } from "../src/protocol";

const frame = (gameId: string, log: [number, string][]): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq: 1,
  gameId,
  phase: "movement",
  round: Math.max(1, ...log.map(([r]) => r)),
  boardRevision: 1,
  boards: [],
  players: [],
  units: [],
  attacks: [],
  log: log.map(([round, text]) => ({ round, text })),
});

describe("GameLog", () => {
  it("keeps rounds that have scrolled out of the gateway's two-round window", () => {
    const log = new GameLog();
    log.update(frame("g", [[1, "a"], [2, "b"]]));
    log.update(frame("g", [[2, "b"], [2, "c"], [3, "d"]]));
    expect([...log.rounds.entries()]).toEqual([
      [1, ["a"]],
      [2, ["b", "c"]],
      [3, ["d"]],
    ]);
  });

  it("never lets a round truncated by the line cap replace a longer copy", () => {
    const log = new GameLog();
    log.update(frame("g", [[2, "x"], [2, "y"], [2, "z"]]));
    const { changed } = log.update(frame("g", [[2, "z"], [3, "q"]]));
    expect(log.rounds.get(2)).toEqual(["x", "y", "z"]);
    expect(changed).toEqual([3]);
  });

  it("reports only changed rounds and resets on a new game", () => {
    const log = new GameLog();
    expect(log.update(frame("g", [[1, "a"]]))).toEqual({ reset: true, changed: [1] });
    expect(log.update(frame("g", [[1, "a"]]))).toEqual({ reset: false, changed: [] });
    expect(log.update(frame("h", [[1, "new game"]]))).toEqual({ reset: true, changed: [1] });
    expect(log.rounds.get(1)).toEqual(["new game"]);
  });

  it("classifies report headers", () => {
    expect(lineKind("-------------------")).toBe("separator");
    expect(lineKind("Initiative Phase for Round #2")).toBe("header");
    expect(lineKind("Movement Phase")).toBe("header");
    expect(lineKind("Rifleman RFL-3N (Red Team) fires Large Laser at Marauder; needs 8, rolls 9 : hits")).toBe("text");
  });
});
