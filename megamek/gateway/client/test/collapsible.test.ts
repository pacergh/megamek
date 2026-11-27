// @vitest-environment happy-dom
// MegaMek web client - the collapsible overlay panel (U-R5). GPLv3, part of MegaMek.
import { beforeEach, describe, expect, it } from "vitest";
import { collapsible, collapseKey, panelCollapsed, rememberCollapsed } from "../src/readout/collapsible";

const store = () => {
  const map = new Map<string, string>();
  return { getItem: (k: string) => map.get(k) ?? null, setItem: (k: string, v: string) => void map.set(k, v), map };
};

describe("collapsible panel", () => {
  let host: HTMLElement;
  beforeEach(() => {
    host = document.createElement("div");
    document.body.append(host);
  });

  it("starts open, with the body to render into and an expanded header", () => {
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: store() });
    expect(p.collapsed).toBe(false);
    expect(host.classList.contains("collapsed")).toBe(false);
    expect(host.querySelector("button")!.getAttribute("aria-expanded")).toBe("true");
    expect(p.body.classList.contains("panel-body")).toBe(true);
  });

  it("folds and unfolds on a click, and says which it will do", () => {
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: store() });
    const button = host.querySelector("button")!;
    button.click();
    expect([p.collapsed, host.classList.contains("collapsed"), button.getAttribute("aria-expanded"), button.title]).toEqual([
      true, true, "false", "Show combat readout",
    ]);
    button.click();
    expect([p.collapsed, button.getAttribute("aria-expanded"), button.title]).toEqual([false, "true", "Hide combat readout"]);
  });

  it("remembers the fold for the next visit, per panel", () => {
    const s = store();
    collapsible(host, { id: "combat-readout", title: "Combat readout", storage: s }).toggle(true);
    expect(s.map.get(collapseKey("combat-readout"))).toBe("1");
    expect(panelCollapsed("combat-readout", s)).toBe(true);
    expect(panelCollapsed("another", s)).toBe(false);

    const again = document.createElement("div");
    expect(collapsible(again, { id: "combat-readout", title: "Combat readout", storage: s }).collapsed).toBe(true);
    expect(again.classList.contains("collapsed")).toBe(true);
  });

  it("keeps rendering into the body while folded, so it reopens up to date", () => {
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: store() });
    p.toggle(true);
    p.body.append(document.createTextNode("Round 4"));
    expect(p.body.textContent).toBe("Round 4");
    p.toggle(false);
    expect(host.classList.contains("collapsed")).toBe(false);
  });

  it("shows a summary in the header while folded, and clears it", () => {
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: store() });
    p.setSummary("Round 3 · Blackhearts");
    expect(host.querySelector(".panel-summary")!.textContent).toBe("Round 3 · Blackhearts");
    p.setSummary(null);
    expect(host.querySelector(".panel-summary")!.textContent).toBe("");
  });

  it("works with storage blocked (private mode): open each visit, no throw", () => {
    const blocked = {
      getItem: () => { throw new Error("blocked"); },
      setItem: () => { throw new Error("blocked"); },
    };
    expect(panelCollapsed("x", blocked)).toBe(false);
    expect(() => rememberCollapsed("x", blocked, true)).not.toThrow();
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: blocked });
    expect(() => p.toggle(true)).not.toThrow();
    expect(p.collapsed).toBe(true);
  });

  it("works with no storage at all", () => {
    const p = collapsible(host, { id: "x", title: "Combat readout", storage: null });
    expect(p.collapsed).toBe(false);
    expect(() => p.toggle(true)).not.toThrow();
  });
});
