// MegaMek spectator client - terrain parsing tests (protocol 0.2 exits). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { describeTerrain, exitDirections, parseEntry, parseExits, parseTerrain } from "../src/terrain";

describe("terrain entries", () => {
  it("parses name:level and name:level@exits", () => {
    expect(parseEntry("woods:2")).toEqual({ name: "woods", level: 2, exits: undefined });
    expect(parseEntry("road:1@9")).toEqual({ name: "road", level: 1, exits: 9 });
    expect(parseEntry("water:-1")).toEqual({ name: "water", level: -1, exits: undefined });
    expect(parseEntry("garbage")).toBeNull();
  });

  it("levels ignore exits; exits are kept per terrain", () => {
    const entries = ["road:1@9", "woods:1", "cliff_top:1@6"];
    expect([...parseTerrain(entries)]).toEqual([
      ["road", 1],
      ["woods", 1],
      ["cliff_top", 1],
    ]);
    expect([...parseExits(entries)]).toEqual([
      ["road", 9],
      ["cliff_top", 6],
    ]);
  });

  it("exit bits are MegaMek directions (bit 0 = N, clockwise)", () => {
    expect(exitDirections(9)).toEqual([0, 3]); // north-south road
    expect(exitDirections(0b110110)).toEqual([1, 2, 4, 5]);
    expect(exitDirections(0)).toEqual([]);
  });

  it("descriptions drop exits and fluff", () => {
    expect(describeTerrain({ x: 0, y: 0, elevation: 0, terrain: ["ground_fluff:1@2", "road:1@9"] })).toBe("road:1");
  });
});
