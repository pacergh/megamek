// MegaMek spectator client - unit helper tests. GPLv3, part of MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { PLAYER_COLOURS, playerColour } from "../src/colours";
import type { StateFrame, UnitView } from "../src/protocol";
import { facingName, heatBand, isEjectedCrew, statusFlags, unitGlyph } from "../src/units";

const here = dirname(fileURLToPath(import.meta.url));
const sample = JSON.parse(readFileSync(resolve(here, "../../docs/sample-state-frame.json"), "utf8")) as StateFrame;
// A fresh, undamaged, not-yet-acted copy of the sample's first unit, so the assertions do not depend on the capture.
const rifleman: UnitView = { ...sample.units[0]!, done: false, destroyed: false, doomed: false, shutdown: false, prone: false };

describe("unit helpers", () => {
  it("names facings clockwise from north", () => {
    expect([0, 1, 2, 3, 4, 5, 6, -1].map(facingName)).toEqual(["N", "NE", "SE", "S", "SW", "NW", "N", "NW"]);
  });

  it("picks glyphs from UnitType names", () => {
    expect(unitGlyph(rifleman)).toBe("M");
    // As seen live: an ejected 'Mek pilot is unitType Infantry, chassis "Pilot", name "Pilot Unnamed".
    const pilot: UnitView = { ...rifleman, unitType: "Infantry", chassis: "Pilot", model: "Unnamed", name: "Pilot Unnamed" };
    expect(isEjectedCrew(pilot)).toBe(true);
    expect(unitGlyph(pilot)).toBe("EJ");
    expect(isEjectedCrew({ ...pilot, chassis: "Vehicle Crew" })).toBe(true);
    expect(isEjectedCrew({ ...pilot, chassis: "Foot Platoon" })).toBe(false);
    expect(unitGlyph({ ...rifleman, unitType: "Tank" })).toBe("T");
  });

  it("flags status", () => {
    expect(statusFlags(rifleman).map((f) => f.label)).toEqual(["operational"]);
    expect(statusFlags({ ...rifleman, destroyed: true, shutdown: true }).map((f) => f.label)).toEqual(["destroyed", "shutdown"]);
  });

  it("bands heat", () => {
    expect([0, 4, 5, 10, 15, 30].map(heatBand)).toEqual([0, 0, 1, 2, 3, 3]);
  });

  it("uses MegaMek's player colours", () => {
    expect(playerColour(sample.players, 1)).toBe(PLAYER_COLOURS["red"]);
    expect(playerColour(sample.players, 2)).toBe(PLAYER_COLOURS["green"]);
    expect(playerColour([], 7)).toMatch(/^#[0-9a-f]{6}$/);
  });
});

describe("PLAYER_COLOURS", () => {
  it("covers every PlayerColour constant", () => {
    const java = readFileSync(resolve(here, "../../../src/megamek/client/ui/util/PlayerColour.java"), "utf8");
    const names = [...java.matchAll(/^\s+([A-Z_]+)\(PlayerColour\.PLAYER_COLOUR_/gm)].map((m) => m[1]!.toLowerCase());
    expect(names.length).toBeGreaterThan(10);
    expect(Object.keys(PLAYER_COLOURS).sort()).toEqual(names.sort());
  });
});
