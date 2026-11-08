// MegaMek web client - the controls registry: integrity and key mapping (UX U2). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { CONTROLS, GROUPS, groupForPhase, keyAction, keysOf, type ControlDef } from "../src/guide/controls";

const all: readonly ControlDef[] = CONTROLS;
const press = (key: string, shiftKey = false) => keyAction({ key, shiftKey });

describe("controls registry", () => {
  it("has unique ids, and each key is bound to one control only", () => {
    expect(new Set(all.map((c) => c.id)).size).toBe(all.length);
    const keys = all.flatMap((c) => c.keys ?? []);
    expect(new Set(keys).size).toBe(keys.length);
  });

  it("every control is in a known section, every section has controls, every control says how and what", () => {
    const groups = new Set(GROUPS.map((g) => g.group));
    for (const c of all) {
      expect(c.groups.length, c.id).toBeGreaterThan(0);
      for (const g of c.groups) expect(groups.has(g), `${c.id} -> ${g}`).toBe(true);
      expect(keysOf(c).length + (c.mouse ? 1 : 0), c.id).toBeGreaterThan(0);
      expect(c.does.length, c.id).toBeGreaterThan(5);
    }
    for (const g of GROUPS) expect(all.some((c) => c.groups.includes(g.group)), g.group).toBe(true);
  });

  it("borrowed keys point at a control that has keys", () => {
    for (const c of all.filter((c) => c.sameKeys)) {
      const other = all.find((o) => o.id === c.sameKeys);
      expect(other?.keys?.length, c.id).toBeGreaterThan(0);
    }
    expect(keysOf(all.find((c) => c.id === "move-confirm")!)).toEqual(["Enter"]);
  });

  it("each playable phase explains what it is for", () => {
    for (const g of ["deployment", "movement", "firing", "physical", "reports"]) {
      expect(GROUPS.find((x) => x.group === g)?.purpose?.length, g).toBeGreaterThan(30);
    }
  });
});

describe("keyAction", () => {
  it("maps every key the client had before the registry", () => {
    expect(press("r")).toBe("rotate-right");
    expect(press("R")).toBe("rotate-right"); // caps lock
    expect(press("R", true)).toBe("rotate-left");
    expect(press("Enter")).toBe("confirm");
    expect(press("Escape")).toBe("cancel");
    expect(press("+", true)).toBe("zoom-in");
    expect(press("=")).toBe("zoom-in");
    expect(press("-")).toBe("zoom-out");
    expect(press("0")).toBe("zoom-fit");
    expect(press("f")).toBe("fire-lines");
    expect(press(" ")).toBe("pause");
    expect(press("ArrowLeft")).toBe("replay-back");
    expect(press("ArrowRight")).toBe("replay-forward");
    expect(press("l")).toBe("live");
    expect(press("L", true)).toBe("live"); // no Shift+L control: falls back to L
  });

  it("opens help with ? or H, and ignores unbound keys", () => {
    expect(press("?", true)).toBe("help");
    expect(press("h")).toBe("help");
    expect(press("x")).toBeNull();
    expect(press("Tab")).toBeNull();
    expect(press("ArrowUp")).toBeNull();
  });
});

describe("groupForPhase", () => {
  it("opens the help at the phase being played", () => {
    expect(groupForPhase("deployment")).toBe("deployment");
    expect(groupForPhase("movement")).toBe("movement");
    expect(groupForPhase("firing_report")).toBe("reports");
    expect(groupForPhase("initiative")).toBe("reports");
    expect(groupForPhase("victory")).toBe("game");
    expect(groupForPhase("lounge")).toBe("anytime");
    expect(groupForPhase(null)).toBe("anytime");
    expect(groupForPhase("targeting")).toBe("anytime");
  });
});
