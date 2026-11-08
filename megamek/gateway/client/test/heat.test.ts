// @vitest-environment happy-dom
// MegaMek web client - heat readout (B3, protocol 0.8). GPLv3, part of MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import type { StateFrame, UnitView } from "../src/protocol";
import { HEAT_SCALE, heatDanger, heatEffects, heatGauge, projectedHeat } from "../src/readout/heat";

const sample = JSON.parse(
  readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "../../docs/sample-state-frame.json"), "utf8"),
) as StateFrame;
const withHeat = (heat: number, heatBuildup: number, heatCapacity: number | null): UnitView =>
  ({ ...sample.units[0]!, heat, heatBuildup, heatCapacity }) as UnitView;

describe("heat scale (display)", () => {
  it("lists the effects in force: the highest step of each kind", () => {
    expect(heatEffects(0)).toEqual([]);
    expect(heatEffects(5)).toEqual(["−1 MP"]);
    expect(heatEffects(9)).toEqual(["−1 MP", "+1 to-hit"]);
    expect(heatEffects(14)).toEqual(["−2 MP", "+2 to-hit", "shutdown, avoid on 4+"]);
    expect(heatEffects(23)).toEqual(["−4 MP", "+3 to-hit", "shutdown, avoid on 8+", "ammo explosion, avoid on 6+"]);
    expect(heatEffects(30)).toEqual(["−5 MP", "+4 to-hit", "ammo explosion, avoid on 8+", "automatic shutdown"]);
  });

  it("follows the engine's thresholds: shutdown rolls from 14 (+2 every 4), ammo from 19, automatic at 30", () => {
    const at = (kind: string) => HEAT_SCALE.filter((s) => s.kind === kind).map((s) => s.heat);
    expect(at("shutdown")).toEqual([14, 18, 22, 26]);
    expect(at("ammo")).toEqual([19, 23, 28]);
    expect(at("mp")).toEqual([5, 10, 15, 20, 25]);
    expect(at("fire")).toEqual([8, 13, 17, 24]);
    expect([0, 5, 14, 19, 30].map(heatDanger)).toEqual([0, 1, 2, 3, 4]);
  });
});

describe("projectedHeat", () => {
  it("is heat + this round's buildup + planned − sinks, never below 0", () => {
    // A Marauder that has moved and fired its PPCs: heat 2, 21 built up this round, 20 heat sinks.
    const marauder = withHeat(2, 21, 20);
    expect(projectedHeat(marauder)).toBe(3);
    expect(projectedHeat(marauder, 10)).toBe(13);
    // Every unit of a real captured frame carries the three numbers.
    for (const u of sample.units) {
      expect(projectedHeat(u)).toBe(u.heatCapacity === null ? null : Math.max(0, u.heat + u.heatBuildup - u.heatCapacity));
    }
    expect(projectedHeat(withHeat(0, 0, 20))).toBe(0);
    expect(projectedHeat(withHeat(5, 0, null))).toBeNull();
  });
});

describe("heatGauge", () => {
  it("draws current and projected heat and spells out the sum", () => {
    const gauge = heatGauge(withHeat(7, 4, 10), 12)!;
    expect(gauge.querySelector(".heat-text")!.textContent).toBe("7 now + 4 this round + 12 planned − 10 sunk → about 13 next turn");
    expect(gauge.querySelector(".heat-effects")!.textContent).toBe("Now: −1 MP");
    expect(gauge.querySelector(".heat-bar")!.getAttribute("aria-valuenow")).toBe("7");
    expect(gauge.querySelector(".next")).not.toBeNull();
    expect(gauge.querySelector(".heat-warn")).toBeNull();
  });

  it("warns when the plan would risk shutdown or an ammo explosion", () => {
    const warn = heatGauge(withHeat(10, 6, 10), 15)!.querySelector(".heat-warn")!;
    expect(warn.textContent).toBe("At 21: shutdown, avoid on 6+ · ammo explosion, avoid on 4+");
    expect(warn.className).toContain("danger-3");
  });

  it("nothing for units without heat (or an older gateway's frame)", () => {
    expect(heatGauge(withHeat(0, 0, null))).toBeNull();
    const old = { ...sample.units[0]! } as Partial<UnitView>;
    delete old.heatCapacity;
    delete old.heatBuildup;
    expect(heatGauge(old as UnitView)).toBeNull();
  });
});
