// MegaMek web client - the guidance strip: a persistent "what to do now" line under the header. GPLv3, part of
// MegaMek.
//
// It only shows what guidanceFor() says; main.ts calls show() on every frame and every orders change, and the DOM is
// touched only when the guidance actually changes (the sentence is a polite live region, so a screen reader hears
// each new instruction once).
import { h, replace } from "../dom";
import type { Guidance, Tone } from "./guidance";
import { toNodes } from "./markup";

export class GuideStrip {
  readonly el: HTMLElement;
  /** Buttons that act on the guidance (Undo, Done, Leave game, help); filled by the owner. */
  readonly actions = h("div", { class: "guide-actions", role: "toolbar", "aria-label": "Turn actions" });
  private readonly chip = h("span", { class: "guide-chip" });
  private readonly text = h("span", { class: "guide-text" });
  private readonly detail = h("span", { class: "guide-detail" });
  private shown = "";
  private tone: Tone | null = null;

  constructor() {
    this.el = h(
      "section",
      { class: "guide", "aria-label": "What to do now" },
      // Chip and sentence form one live region, so the change is read as "Your turn: Place your 'Mech …".
      h(
        "p",
        { class: "guide-line", role: "status", "aria-live": "polite", "aria-atomic": "true" },
        this.chip,
        " ",
        this.text,
        " ",
        this.detail,
      ),
      this.actions,
    );
    // Toolbar buttons don't take focus on a mouse click (keyboard users still Tab to them), so a later Enter
    // confirms the plan rather than pressing the last button clicked.
    this.actions.addEventListener("mousedown", (e) => {
      if ((e.target as Element).closest("button")) e.preventDefault();
    });
  }

  get current(): { tone: Tone | null; text: string } {
    return { tone: this.tone, text: this.text.textContent ?? "" };
  }

  show(g: Guidance): void {
    const flat = (segments: readonly { kind: string; text: string }[] = []) => segments.map((s) => `${s.kind}:${s.text}`).join("|");
    const key = `${g.tone}|${g.label}|${flat(g.segments)}|${flat(g.detail)}`;
    if (key === this.shown) return;
    this.shown = key;
    const turnStarts = g.tone === "act" && this.tone !== "act";
    if (this.tone) this.el.classList.remove(`tone-${this.tone}`);
    this.el.classList.add(`tone-${g.tone}`);
    this.tone = g.tone;
    this.chip.textContent = g.label;
    replace(this.text, ...toNodes(g.segments));
    replace(this.detail, ...toNodes(g.detail ?? []));
    if (turnStarts) {
      // Restart the "your turn" flash (a reflow between remove and add replays the animation).
      this.el.classList.remove("flash");
      void this.el.offsetWidth;
      this.el.classList.add("flash");
    }
  }
}
