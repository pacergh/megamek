// MegaMek web client - first-visit coach marks: four numbered rings round the things a new player needs (the
// guidance strip, the board, the orders area, help) and one card explaining them. GPLv3, part of MegaMek.
//
// Shown once: "Got it" with "Don't show this again" ticked (the default) remembers it in localStorage; the help
// panel can show it again. Storage may be blocked (private mode, previews): every access is wrapped, and without
// storage the tour simply shows once per page load. ?tour=0 suppresses it (launchers, scripted checks).
import { h, replace } from "../dom";
import { parse, toNodes } from "./markup";

export const TOUR_KEY = "mm.tour.seen";

type Store = Pick<Storage, "getItem" | "setItem"> | null;

export function tourSeen(storage: Store): boolean {
  try {
    return storage?.getItem(TOUR_KEY) === "1";
  } catch {
    return false;
  }
}

export function rememberTourSeen(storage: Store): void {
  try {
    storage?.setItem(TOUR_KEY, "1");
  } catch {
    // Not fatal: the tour shows again on the next visit.
  }
}

/** Whether to show the tour on its own on this visit. */
export function autoShowTour(search: string, storage: Store): boolean {
  return new URLSearchParams(search).get("tour") !== "0" && !tourSeen(storage);
}

export function localStore(): Storage | null {
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

/** The tour's copy, in one place. Markup as in the guidance strip. */
export const COACH_TEXT = {
  title: "Welcome — four things to know",
  strip: { title: "What to do now", text: "This line always says your next step. **Done** ([Enter]) carries out your plan; **Undo** ([Esc]) drops it." },
  stripWatching: { title: "What's happening", text: "This line always says what the game is waiting for, and what you can do." },
  board: { title: "The board", text: "Click your units and the highlighted hexes here. Drag to pan, scroll or pinch to zoom, [0] to fit." },
  ordersSeated: { title: "Your orders", text: "The unit you're giving orders to, with its choices: gears, weapons, **Stand still**, **No attack**." },
  ordersWatching: { title: "Play as", text: "You're watching. Pick a side here to take a seat and play." },
  ordersSide: { title: "Players, units and log", text: "You're watching. Who is playing, every unit (click one for details) and the game log." },
  help: { title: "Help", text: "Every control, phase by phase. Press [?] any time." },
  dontShow: "Don't show this again",
  gotIt: "Got it",
} as const;

export interface CoachMark {
  title: string;
  text: string;
  /** What it points at; a mark without one is still explained on the card. */
  el: Element | null;
}

export class CoachMarks {
  readonly el: HTMLElement;
  private readonly rings = h("div", { class: "coach-rings", "aria-hidden": "true" });
  private readonly list = h("ol", { class: "coach-list", id: "coach-list" });
  private readonly again = h("input", { type: "checkbox", checked: true }) as HTMLInputElement;
  private readonly gotIt = h("button", { class: "small primary" }, COACH_TEXT.gotIt);
  private marks: CoachMark[] = [];

  /** `marks` is asked again on every reposition, so a mark follows its element (and the seat's role). */
  constructor(
    private readonly source: () => CoachMark[],
    private readonly storage: () => Store,
  ) {
    const card = h(
      "div",
      { class: "coach-card", role: "dialog", "aria-modal": "true", "aria-labelledby": "coach-title", "aria-describedby": "coach-list" },
      h("h2", { id: "coach-title" }, COACH_TEXT.title),
      this.list,
      h("div", { class: "coach-foot" }, h("label", {}, this.again, ` ${COACH_TEXT.dontShow}`), this.gotIt),
    );
    this.el = h("div", { class: "coach", hidden: true }, this.rings, card);
    this.gotIt.addEventListener("click", () => this.dismiss());
    // Clicks on the dimmed page do nothing and don't take focus off the card.
    this.el.addEventListener("mousedown", (e) => {
      if (!(e.target as Element).closest(".coach-card")) e.preventDefault();
    });
    this.el.addEventListener("keydown", (e) => {
      if (e.key === "Escape") {
        e.preventDefault();
        this.dismiss();
      } else if (e.key === "Tab") {
        // Keep focus on the card (aria-modal): its only controls are the checkbox and Got it.
        e.preventDefault();
        (document.activeElement === this.gotIt ? this.again : this.gotIt).focus();
      }
    });
  }

  get open(): boolean {
    return !this.el.hidden;
  }

  show(): void {
    this.el.hidden = false;
    this.marks = this.source();
    replace(
      this.list,
      ...this.marks.map((m) => h("li", {}, h("strong", {}, m.title), " — ", ...toNodes(parse(m.text)))),
    );
    this.reposition();
    this.gotIt.focus();
  }

  /** Got it (or Esc): closes; remembers it when "Don't show this again" is ticked. */
  dismiss(): void {
    if (!this.open) return;
    if (this.again.checked) rememberTourSeen(this.storage());
    this.el.hidden = true;
    if (this.el.contains(document.activeElement)) (document.activeElement as HTMLElement).blur();
  }

  /** Puts the rings back round their elements (after a resize or a layout change). */
  reposition(): void {
    if (!this.open) return;
    this.marks = this.source();
    const rings: HTMLElement[] = [];
    this.marks.forEach((m, i) => {
      const r = m.el?.getBoundingClientRect();
      if (!r || (r.width === 0 && r.height === 0)) return;
      const pad = 4;
      const top = Math.max(2, r.top - pad);
      const left = Math.max(2, r.left - pad);
      const width = Math.min(window.innerWidth - 2, r.right + pad) - left;
      const height = Math.min(window.innerHeight - 2, r.bottom + pad) - top;
      rings.push(
        h(
          "div",
          { class: "coach-ring", style: `top:${top}px;left:${left}px;width:${width}px;height:${height}px` },
          h("span", { class: "coach-num" }, i + 1),
        ),
      );
    });
    replace(this.rings, ...rings);
  }
}
