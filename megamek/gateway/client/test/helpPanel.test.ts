// @vitest-environment happy-dom
// MegaMek web client - the help panel renders the controls registry and toggles (UX U2). GPLv3, part of MegaMek.
import { afterEach, describe, expect, it, vi } from "vitest";
import { CONTROLS, GROUPS, keysOf, type ControlDef } from "../src/guide/controls";
import { HelpPanel, TOUCH_NOTE } from "../src/guide/helpPanel";

function mount(options: { tour?: () => void } = {}): HelpPanel {
  const panel = new HelpPanel(options);
  document.body.append(panel.button, panel.el);
  return panel;
}

afterEach(() => document.body.replaceChildren());

describe("HelpPanel", () => {
  it("renders every section of the registry, in order, with each phase's purpose", () => {
    const panel = mount();
    const sections = [...panel.el.querySelectorAll("section.help-group")];
    expect(sections.map((s) => s.getAttribute("data-group"))).toEqual(GROUPS.map((g) => g.group));
    expect(sections.map((s) => s.querySelector("h3")!.textContent)).toEqual(GROUPS.map((g) => g.title));
    const movement = panel.el.querySelector('[data-group="movement"] .purpose')!.textContent!;
    expect(movement).toContain("one unit at a time");
    expect(panel.el.textContent).toContain(TOUCH_NOTE);
  });

  it("lists every control in each of its sections, with its keys as key caps", () => {
    const panel = mount();
    for (const c of CONTROLS as readonly ControlDef[]) {
      for (const g of c.groups) {
        const row = panel.el.querySelector(`[data-group="${g}"] li[data-control="${c.id}"]`);
        expect(row, `${c.id} in ${g}`).not.toBeNull();
        expect([...row!.querySelectorAll(".how kbd")].map((k) => k.textContent)).toEqual([...keysOf(c)]);
        expect(row!.querySelector(".does")!.textContent!.length).toBeGreaterThan(5);
      }
    }
    // Markup is rendered, not shown raw.
    expect(panel.el.textContent).not.toMatch(/\*\*/);
    const rotate = panel.el.querySelector('[data-group="deployment"] li[data-control="rotate-right"]')!;
    expect(rotate.textContent).toBe("R or ↻Turn clockwise: the unit being placed, a planned move's final facing, or one turn step.");
  });

  it("lists each phase's controls in the order you use them", () => {
    const panel = mount();
    const ids = (g: string) => [...panel.el.querySelectorAll(`[data-group="${g}"] li`)].map((li) => li.getAttribute("data-control"));
    expect(ids("deployment")).toEqual(["deploy-hex", "rotate-right", "rotate-left", "deploy-confirm", "deploy-undo", "mine-type", "mine-place", "mine-confirm"]);
    expect(ids("movement")).toEqual([
      "move-envelope",
      "move-gear",
      "move-preview",
      "move-plan",
      "step-forward",
      "step-back",
      "undo-step",
      "rotate-right",
      "rotate-left",
      "move-confirm",
      "move-still",
      "stance",
      "charge",
      "unjam",
      "clear-mine",
      "move-undo",
    ]);
    expect(ids("firing")).toEqual([
      "fire-target",
      "fire-weapons",
      "torso-twist",
      "weapon-mode",
      "weapon-ammo",
      "aim-shot",
      "called-shot",
      "fire-hold",
      "fire-confirm",
      "fire-none",
      "fire-undo",
      "fire-lines",
    ]);
    expect(ids("physical")).toEqual(["physical-target", "physical-club", "physical-confirm", "fire-none", "fire-undo"]);
  });

  it("starts closed; the button and toggle() open and close it, moving focus sensibly", () => {
    const panel = mount();
    expect(panel.open).toBe(false);
    expect(panel.el.hidden).toBe(true);
    expect(panel.button.getAttribute("aria-expanded")).toBe("false");
    expect(panel.button.getAttribute("aria-controls")).toBe(panel.el.id);

    panel.button.click();
    expect(panel.open).toBe(true);
    expect(panel.button.getAttribute("aria-expanded")).toBe("true");
    expect(document.activeElement).toBe(panel.el.querySelector("h2"));

    // Opened with a key (nothing focused): closing leaves nothing focused, so Enter goes back to the game.
    panel.toggle(false);
    expect(panel.open).toBe(false);
    expect(document.activeElement).toBe(document.body);

    // Opened from the focused button (keyboard user): focus goes back to it.
    panel.button.focus();
    panel.button.click();
    expect(document.activeElement).toBe(panel.el.querySelector("h2"));
    panel.toggle(false);
    expect(document.activeElement).toBe(panel.button);

    panel.toggle();
    expect(panel.open).toBe(true);
    (panel.el.querySelector('button[aria-label="Close help"]') as HTMLButtonElement).click();
    expect(panel.open).toBe(false);
  });

  it("marks the current phase's section", () => {
    const panel = mount();
    panel.setPhase("firing");
    expect(panel.el.querySelector(".help-group.now")!.getAttribute("data-group")).toBe("firing");
    panel.setPhase("end_report");
    expect([...panel.el.querySelectorAll(".help-group.now")].map((s) => s.getAttribute("data-group"))).toEqual(["reports"]);
  });

  it("offers the intro tour again when asked to", () => {
    const tour = vi.fn();
    const panel = mount({ tour });
    panel.toggle(true);
    const button = [...panel.el.querySelectorAll("button")].find((b) => b.textContent === "Show the intro tour again")!;
    button.click();
    expect(tour).toHaveBeenCalledOnce();
    expect(panel.open).toBe(false);
    expect(mount().el.textContent).not.toContain("intro tour");
  });
});
