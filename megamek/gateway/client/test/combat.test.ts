// @vitest-environment happy-dom
// MegaMek web client - the combat readout up front (Solaris VII play UI, D3): initiative per round, hits with the
// engine's armor-left, heat warnings. Driven by a recorded state frame plus the additive 0.10 keys. GPLv3, part of
// MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import type { HeatRiskView, HitView, StateFrame } from "../src/protocol";
import { combatReadout, heatWarnings, hitLeft, hitLines, hitsOn, initiativeRows, unitCombatSection } from "../src/readout/combat";

const sample = JSON.parse(
  readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "../../docs/sample-state-frame.json"), "utf8"),
) as StateFrame;

const [a, b] = sample.units;
const frame = (over: Partial<StateFrame>): StateFrame => ({ ...sample, ...over });
const hit = (over: Partial<HitView>): HitView => ({
  round: 3, attackIndex: 0, targetId: b!.id, location: "LA", damage: 8, internal: false, armorLeft: 4, internalLeft: null, armorDestroyed: false, sectionDestroyed: false, ...over,
});
const risk = (over: Partial<HeatRiskView>): HeatRiskView => ({
  unitId: a!.id, heat: 17, level: "shutdown", shutdownAvoid: 6, firstShutdownHeat: 14, ammoRiskHeat: 19, autoShutdownHeat: 30, shutdown: false, ...over,
});
const attack = { round: 3, index: 0, kind: "weapon", attackerId: a!.id, targetId: b!.id, target: b!.name, weapon: "Large Laser", toHit: 7, roll: 9, hit: true, damage: 8, locations: ["LA"] };

describe("initiative at the top of the round", () => {
  it("shows each side's roll, the winner marked, and who moves first", () => {
    const state = frame({
      round: 3,
      initiative: [
        { teamId: 1, playerIds: [sample.players[0]!.id], unitId: null, rolls: [11], text: "11[9+2]", rank: 1 },
        { teamId: 2, playerIds: [sample.players[1]!.id], unitId: null, rolls: [7], text: "7[5+2]", rank: 2 },
      ],
      attacks: [],
    });
    const rows = initiativeRows(state);
    expect(rows.map((r) => [r.roll, r.won])).toEqual([[11, true], [7, false]]);
    const el = combatReadout(state)!;
    const init = el.querySelector("[data-readout=initiative]")!;
    expect(init.textContent).toContain("Round 3 initiative");
    expect(init.textContent).toContain("★ ");
    expect(init.textContent).toContain("11[9+2]");
    expect(init.textContent).toContain(`${sample.players[1]!.name} moves first`);
  });
});

describe("attack resolution: damage → location → armor left", () => {
  it("reads the engine's own lines for what was left", () => {
    expect(hitLeft(hit({}), "Left Arm (LA)")).toEqual({ text: "4 armor left", tone: "armor" });
    expect(hitLeft(hit({ armorLeft: 0, armorDestroyed: true, internalLeft: 6 }), "LA").text).toBe("armor gone — 6 internal structure left");
    expect(hitLeft(hit({ internal: true, armorLeft: null, internalLeft: 2 }), "LA").text).toBe("2 internal structure left");
    expect(hitLeft(hit({ internal: true, internalLeft: 0, sectionDestroyed: true }), "Left Arm (LA)")).toEqual({ text: "Left Arm (LA) destroyed", tone: "destroyed" });
    expect(hitLeft(hit({ armorLeft: null }), "LA")).toEqual({ text: "armor left not reported", tone: "unknown" });
  });

  it("ties each hit to its attack and its target, readable on the bar and the target's panel", () => {
    const state = frame({ attacks: [attack], hits: [hit({}), hit({ location: "LT", damage: 5, armorLeft: null, armorDestroyed: true, internalLeft: 9 })] });
    const lines = hitLines(state);
    expect(lines).toHaveLength(2);
    expect(lines[0]).toMatchObject({ attacker: a!.name, target: b!.name, weapon: "Large Laser", damage: 8, left: "4 armor left" });
    expect(hitsOn(state, b!.id)).toHaveLength(2);
    expect(hitsOn(state, a!.id)).toHaveLength(0);
    const bar = combatReadout(state)!.querySelector("[data-readout=hits]")!;
    expect(bar.textContent).toContain(`${a!.name} → ${b!.name}: Large Laser, 8 to`);
    expect(bar.textContent).toContain("4 armor left");
    const panel = unitCombatSection(state, b!.id).map((e) => e.textContent).join(" ");
    expect(panel).toContain("Hits taken this round");
    expect(panel).toContain("armor gone — 9 internal structure left");
  });

  it("shows nothing invented for an older gateway (no hits key)", () => {
    expect(hitLines(frame({ attacks: [attack], hits: undefined }))).toEqual([]);
  });
});

describe("overheat warning", () => {
  it("words the engine's levels and Avoid number", () => {
    const state = frame({ heatRisks: [risk({}), risk({ unitId: b!.id, heat: 21, level: "ammo", shutdownAvoid: 8 }), risk({ unitId: 999, heat: 30, level: "auto", shutdownAvoid: null, shutdown: true })] });
    expect(heatWarnings(state).map((w) => w.text)).toEqual([
      "heat 17: shutdown risk (14+) — avoid shutdown on 6+",
      "heat 21: ammunition may explode (19+) — avoid shutdown on 8+",
      "heat 30: automatic shutdown (30+) · shut down",
    ]);
  });

  it("puts a prominent warning on the unit — the bar and its panel — once it crosses the threshold", () => {
    const cool = frame({ attacks: [], initiative: [], heatRisks: undefined });
    expect(combatReadout(cool)).toBeNull();
    expect(unitCombatSection(cool, a!.id)).toEqual([]);
    const hot = frame({ attacks: [], initiative: [], heatRisks: [risk({})] });
    const bar = combatReadout(hot)!.querySelector("[data-readout=heat]")!;
    expect(bar.getAttribute("role")).toBe("alert");
    expect(bar.querySelector(`.heat-warning[data-unit="${a!.id}"]`)!.textContent).toContain("shutdown risk");
    const panel = unitCombatSection(hot, a!.id)[0]!;
    expect(panel.className).toContain("heat-warning");
    expect(panel.textContent).toContain("Overheating");
  });
});
