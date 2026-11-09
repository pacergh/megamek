// MegaMek web client - minefields on the board (M2, protocol 0.9). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { MINE_TYPES, MineLayer, describeMines, mineName } from "../src/mineLayer";
import type { MinefieldView, PlayerView } from "../src/protocol";

const players: PlayerView[] = [
  { id: 1, name: "Red", team: 1, colour: "red", bot: false, observer: false, ghost: false, done: false },
  { id: 2, name: "Blue", team: 2, colour: "blue", bot: false, observer: false, ghost: false, done: false },
];
const mine = (x: number, y: number, type: string, density: number, ownerId: number, setting: number | null = null): MinefieldView => ({
  pos: { x, y },
  type,
  density,
  ownerId,
  setting,
});

describe("MineLayer", () => {
  it("keeps the frame's minefields by hex; an older frame (no field) has none", () => {
    let draws = 0;
    const layer = new MineLayer(() => draws++);
    layer.update([mine(3, 3, "conventional", 20, 1), mine(3, 3, "vibrabomb", 15, 1, 60), mine(5, 1, "inferno", 10, 2)], players);
    expect(layer.at(3, 3).map((m) => m.type)).toEqual(["conventional", "vibrabomb"]);
    expect(layer.at(4, 4)).toEqual([]);
    expect(layer.count).toBe(3);
    layer.update(undefined, players);
    expect(layer.count).toBe(0);
    expect(draws).toBe(2);
  });

  it("names every engine type and describes a hex's minefields with their owners", () => {
    for (const t of ["conventional", "command-detonated", "vibrabomb", "active", "emp", "inferno", "tripwire", "pitfall"]) {
      expect(MINE_TYPES[t]?.letter, t).toMatch(/^[A-Z]$/);
    }
    expect(mineName("command-detonated")).toBe("Command-detonated");
    expect(mineName("new-kind")).toBe("new-kind");
    expect(describeMines([], players)).toBe("");
    expect(describeMines([mine(3, 3, "conventional", 20, 1), mine(3, 3, "vibrabomb", 15, 2, 60)], players)).toBe(
      "Minefields: Conventional 20 (Red), Vibrabomb 15, ≥60 t (Blue)",
    );
  });
});
