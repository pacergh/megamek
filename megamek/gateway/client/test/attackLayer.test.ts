// MegaMek spectator client - fire line grouping and animation scheduling tests. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { attackKey, pairAttacks, scheduleNew } from "../src/attackLayer";
import type { AttackView } from "../src/protocol";

const attack = (index: number, attackerId: number, targetId: number | null, hit: boolean | null, damage = 0): AttackView => ({
  round: 3,
  index,
  kind: "weapon",
  attackerId,
  targetId,
  target: targetId === null ? "Hex 0101" : `unit ${targetId}`,
  weapon: "Medium Laser",
  toHit: 8,
  roll: 9,
  hit,
  damage,
  locations: damage ? ["CT"] : [],
});

describe("pairAttacks", () => {
  it("groups by attacker and target and sums hits and damage; hex targets get no line", () => {
    const pairs = pairAttacks([attack(0, 1, 2, true, 5), attack(1, 1, 2, false), attack(2, 2, 1, true, 8), attack(3, 1, null, true)]);
    expect(pairs).toHaveLength(2);
    expect(pairs[0]).toMatchObject({ attackerId: 1, targetId: 2, hits: 1, misses: 1, damage: 5 });
    expect(pairs[1]).toMatchObject({ attackerId: 2, targetId: 1, hits: 1, misses: 0, damage: 8 });
  });
});

describe("scheduleNew", () => {
  it("animates only attacks not seen before, staggered in report order", () => {
    const seen = new Set<string>();
    const first = scheduleNew("g", [attack(0, 1, 2, true), attack(1, 1, 2, false)], seen, 1000);
    expect([...first.values()]).toEqual([1000, 1140]);
    const second = scheduleNew("g", [attack(0, 1, 2, true), attack(1, 1, 2, false), attack(2, 2, 1, true)], seen, 2000);
    expect([...second.keys()]).toEqual([attackKey("g", attack(2, 2, 1, true))]);
    expect([...second.values()]).toEqual([2000]);
  });

  it("a big batch (joining mid-round) is marked seen without animating", () => {
    const seen = new Set<string>();
    const many = Array.from({ length: 60 }, (_, i) => attack(i, 1, 2, i % 2 === 0));
    expect(scheduleNew("g", many, seen, 0).size).toBe(0);
    expect(seen.size).toBe(60);
  });
});
