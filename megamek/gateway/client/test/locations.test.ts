// @vitest-environment happy-dom
// MegaMek web client - per-location damage readout (B1, protocol 0.8). GPLv3, part of MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it, vi } from "vitest";
import type { LocationView, StateFrame, UnitView } from "../src/protocol";
import { dollLayout, healthTone, locationHealth, locationReadout } from "../src/readout/locations";

const sample = JSON.parse(
  readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "../../docs/sample-state-frame.json"), "utf8"),
) as StateFrame;
/** The captured frame's damaged Rifleman. */
const rifleman = sample.units.find((u) => u.name.startsWith("Rifleman"))!;

const loc = (abbr: string, extra: Partial<LocationView> = {}): LocationView => ({
  abbr,
  name: abbr,
  armor: 10,
  armorMax: 10,
  rear: null,
  rearMax: null,
  internal: 5,
  internalMax: 5,
  destroyed: false,
  ...extra,
});

describe("location layout and tones", () => {
  it("recognises biped, quad and tripod 'Meks; anything else gets a list", () => {
    expect(dollLayout(rifleman.locations)).toBe("biped");
    expect(dollLayout(["HD", "CT", "RT", "LT", "FRL", "FLL", "RRL", "RLL"].map((a) => loc(a)))).toBe("quad");
    expect(dollLayout(["HD", "CT", "RT", "LT", "RA", "LA", "RL", "LL", "CL"].map((a) => loc(a)))).toBe("tripod");
    expect(dollLayout(["FR", "RS", "LS", "RR", "TU"].map((a) => loc(a)))).toBeNull();
  });

  it("ramps from intact through worn armor to structure damage and destruction", () => {
    expect(healthTone(locationHealth(loc("LA")), false)).toBe("ok");
    expect(healthTone(locationHealth(loc("LA", { armor: 6 })), false)).toBe("mid");
    expect(healthTone(locationHealth(loc("LA", { armor: 2 })), false)).toBe("low");
    expect(healthTone(locationHealth(loc("LA", { armor: 0, internal: 3 })), false)).toBe("is");
    expect(healthTone(locationHealth(loc("LA", { destroyed: true, armor: 0, internal: 0 })), true)).toBe("gone");
    // Rear armor counts towards a torso's health.
    expect(locationHealth(loc("CT", { rear: 0, rearMax: 10 }))).toBeLessThan(locationHealth(loc("CT", { rear: 10, rearMax: 10 })));
  });
});

describe("locationReadout", () => {
  it("shows the engine's per-location numbers for a damaged 'Mek", () => {
    const doll = locationReadout(rifleman)!;
    const cells = [...doll.querySelectorAll<HTMLElement>(".loc:not(.void)")];
    expect(cells.map((c) => c.querySelector(".ab")!.textContent)).toEqual(["HD", "LA", "LT", "CT", "RT", "RA", "LL", "RL"]);
    for (const l of rifleman.locations) {
      const cell = cells.find((c) => c.querySelector(".ab")!.textContent === l.abbr)!;
      expect(cell.querySelector(".ar")!.textContent, l.abbr).toBe(l.destroyed ? "—" : String(l.armor));
      expect(cell.querySelector(".is")!.textContent, l.abbr).toBe(l.destroyed ? "✕" : String(l.internal));
      expect(cell.querySelector(".rr")?.textContent ?? null, l.abbr).toBe(l.rear !== null ? `r${l.destroyed ? "—" : l.rear}` : null);
      expect(cell.title).toContain(l.destroyed ? "destroyed" : `armor ${l.armor}/${l.armorMax}`);
    }
    // The capture has damaged locations: they are not all green.
    expect(cells.some((c) => !c.classList.contains("tone-ok"))).toBe(true);
  });

  it("can pick a location (aimed shots), but not a destroyed one", () => {
    const unit: UnitView = { ...rifleman, locations: [...rifleman.locations] };
    unit.locations[5] = { ...unit.locations[5]!, destroyed: true, armor: 0, internal: 0 };
    const pick = vi.fn();
    const doll = locationReadout(unit, pick, "CT")!;
    const buttons = [...doll.querySelectorAll<HTMLButtonElement>("button.loc")];
    expect(buttons).toHaveLength(8);
    expect(doll.querySelector(".chosen .ab")!.textContent).toBe("CT");
    buttons.find((b) => b.querySelector(".ab")!.textContent === "HD")!.click();
    expect(pick).toHaveBeenCalledWith("HD");
    buttons.find((b) => b.classList.contains("tone-gone"))!.click();
    expect(pick).toHaveBeenCalledTimes(1);
  });

  it("an older gateway's frame without locations renders no readout", () => {
    const old = { ...rifleman } as Partial<UnitView>;
    delete old.locations;
    expect(locationReadout(old as UnitView)).toBeNull();
  });
});
