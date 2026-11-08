// @vitest-environment happy-dom
// MegaMek web client - critical alerts and lasting critical damage (B4, protocol 0.8). GPLv3, part of MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import type { CritView, EventView, StateFrame, UnitView } from "../src/protocol";
import { AlertFeed, alertCard, critChips, critLabel, eventStyle } from "../src/readout/alerts";
import { UnitPanel } from "../src/unitPanel";

const sample = JSON.parse(
  readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "../../docs/sample-state-frame.json"), "utf8"),
) as StateFrame;
/** A unit of the captured frame with lasting critical damage. */
const damaged = sample.units.find((u) => u.crits.length > 0)!;

const event = (index: number, kind: string, unitId: number | null = 201, round = 10): EventView => ({
  round,
  index,
  kind,
  unitId,
  text: `${kind} ${index}`,
});

describe("AlertFeed", () => {
  it("records what a game already had, then alerts each new event once", () => {
    const feed = new AlertFeed();
    expect(feed.take(sample)).toEqual([]); // joining mid-round: old news, in the log already
    const next = { ...sample, events: [...sample.events!, event(sample.events!.length, "ammo")] };
    expect(feed.take(next).map((e) => e.kind)).toEqual(["ammo"]);
    expect(feed.take(next)).toEqual([]);
    // Next round, index 0 again: a different event.
    expect(feed.take({ ...sample, round: 11, events: [event(0, "destroyed", 201, 11)] }).map((e) => e.kind)).toEqual(["destroyed"]);
    // A new game starts over without alerting its existing events.
    expect(feed.take({ ...sample, gameId: "other", events: [event(0, "crit")] })).toEqual([]);
  });

  it("an older gateway's frame has no events", () => {
    const feed = new AlertFeed();
    const old = { ...sample } as Partial<StateFrame>;
    delete old.events;
    expect(feed.take(old as StateFrame)).toEqual([]);
    expect(feed.take(old as StateFrame)).toEqual([]);
  });
});

describe("alert cards", () => {
  it("say what happened to whom, with the engine's report line", () => {
    expect(sample.events!.map((e) => e.kind)).toContain("crit");
    const crit = sample.events!.find((e) => e.kind === "crit")!;
    const card = alertCard(crit, sample);
    expect(card.querySelector(".alert-title")!.textContent).toBe("Critical hit — Marauder MAD-3R");
    expect(card.querySelector(".alert-text")!.textContent).toBe(crit.text);
    expect(card.className).toBe("alert tone-warn");
  });

  it("the worst events are red and stay longest", () => {
    expect(eventStyle("ammo")).toMatchObject({ tone: "bad", ms: 10_000 });
    expect(eventStyle("destroyed").tone).toBe("bad");
    expect(eventStyle("startup").tone).toBe("info");
    expect(eventStyle("something-new")).toMatchObject({ title: "something-new", tone: "warn" });
  });
});

describe("lasting critical damage", () => {
  const crit = (kind: string, location: string | null, name: string, hits = 1): CritView => ({ kind, location, name, hits });

  it("labels each kind", () => {
    expect(critLabel(crit("weapon", "RA", "+PPC"))).toBe("RA +PPC ✕");
    expect(critLabel(crit("engine", null, "Engine", 2))).toBe("Engine ×2");
    expect(critLabel(crit("gyro", null, "Standard Gyro"))).toBe("Standard Gyro");
    expect(critLabel(crit("actuator", "LA", "Lower Arm"))).toBe("LA Lower Arm");
    expect(critLabel(crit("jammed", "RT", "AC/5"))).toBe("AC/5 jammed");
  });

  it("shows chips and a list badge; none for an undamaged unit or an older frame", () => {
    const chips = critChips(damaged)!;
    expect([...chips.querySelectorAll(".crit")].map((c) => c.textContent)).toEqual(damaged.crits.map(critLabel));
    expect(critChips({ ...damaged, crits: [] })).toBeNull();
    const old = { ...damaged } as Partial<UnitView>;
    delete old.crits;
    expect(critChips(old as UnitView)).toBeNull();

    const panel = new UnitPanel(() => {});
    panel.update(sample);
    const row = panel.listSection.querySelector(`li[data-id="${damaged.id}"] .mini`)!;
    // A destroyed unit's row says so instead of its numbers; a live one ends with the crit count.
    if (!damaged.destroyed && !damaged.removed) expect(row.textContent).toMatch(new RegExp(`⚠${damaged.crits.length}$`));
    panel.select(damaged.id);
    expect(panel.detailSection.querySelector(".crits")).not.toBeNull();
  });
});
