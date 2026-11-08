// @vitest-environment happy-dom
// MegaMek web client - first-visit coach marks: show-once logic and the overlay (UX U4). GPLv3, part of MegaMek.
import { afterEach, describe, expect, it } from "vitest";
import { COACH_TEXT, CoachMarks, TOUR_KEY, autoShowTour, rememberTourSeen, tourSeen, type CoachMark } from "../src/guide/coachMarks";

class MemoryStorage {
  data = new Map<string, string>();
  getItem(k: string) {
    return this.data.get(k) ?? null;
  }
  setItem(k: string, v: string) {
    this.data.set(k, v);
  }
}

const blocked = {
  getItem(): string | null {
    throw new Error("SecurityError");
  },
  setItem(): void {
    throw new Error("QuotaExceededError");
  },
};

describe("show once", () => {
  it("shows on a first visit, not after it was remembered, never with ?tour=0", () => {
    const storage = new MemoryStorage();
    expect(autoShowTour("", storage)).toBe(true);
    expect(autoShowTour("?seat=Red&tour=0", storage)).toBe(false);
    rememberTourSeen(storage);
    expect(storage.getItem(TOUR_KEY)).toBe("1");
    expect(tourSeen(storage)).toBe(true);
    expect(autoShowTour("?seat=Red", storage)).toBe(false);
  });

  it("works without storage: blocked or missing storage never throws, and the tour still shows", () => {
    expect(() => rememberTourSeen(blocked)).not.toThrow();
    expect(tourSeen(blocked)).toBe(false);
    expect(autoShowTour("", blocked)).toBe(true);
    expect(autoShowTour("", null)).toBe(true);
    expect(() => rememberTourSeen(null)).not.toThrow();
  });
});

/** An element with a layout box (happy-dom does no layout). */
function boxed(top: number, left: number, width: number, height: number): HTMLElement {
  const el = document.createElement("div");
  el.getBoundingClientRect = () => ({ top, left, width, height, right: left + width, bottom: top + height, x: left, y: top, toJSON() {} }) as DOMRect;
  document.body.append(el);
  return el;
}

function mount(storage: MemoryStorage | typeof blocked, marks?: CoachMark[]) {
  const all = marks ?? [
    { ...COACH_TEXT.strip, el: boxed(50, 0, 600, 30) },
    { ...COACH_TEXT.board, el: boxed(90, 0, 600, 500) },
    { ...COACH_TEXT.ordersSeated, el: boxed(90, 620, 300, 200) },
    { ...COACH_TEXT.help, el: boxed(50, 860, 60, 26) },
  ];
  const coach = new CoachMarks(() => all, () => storage);
  document.body.append(coach.el);
  return coach;
}

afterEach(() => document.body.replaceChildren());

describe("CoachMarks", () => {
  it("is hidden until shown; then rings the four things and explains them on a dialog card", () => {
    const coach = mount(new MemoryStorage());
    expect(coach.open).toBe(false);
    coach.show();
    expect(coach.open).toBe(true);
    const card = coach.el.querySelector(".coach-card")!;
    expect(card.getAttribute("role")).toBe("dialog");
    expect(card.getAttribute("aria-modal")).toBe("true");
    const items = [...coach.el.querySelectorAll(".coach-list li")].map((li) => li.textContent);
    expect(items).toHaveLength(4);
    expect(items[0]).toBe("What to do now — This line always says your next step. Done (Enter) carries out your plan; Undo (Esc) drops it.");
    expect(items[3]).toBe("Help — Every control, phase by phase. Press ? any time.");
    const rings = [...coach.el.querySelectorAll<HTMLElement>(".coach-ring")];
    expect(rings.map((r) => r.textContent)).toEqual(["1", "2", "3", "4"]);
    expect(rings[2]!.style.left).toBe("616px");
    expect(document.activeElement?.textContent).toBe("Got it");
  });

  it("Got it with 'Don't show this again' ticked (the default) remembers it", () => {
    const storage = new MemoryStorage();
    const coach = mount(storage);
    coach.show();
    (coach.el.querySelector(".coach-foot button") as HTMLButtonElement).click();
    expect(coach.open).toBe(false);
    expect(tourSeen(storage)).toBe(true);
    expect(coach.el.contains(document.activeElement)).toBe(false);
  });

  it("unticked, it only closes; it can be shown again (from help) and Esc closes it", () => {
    const storage = new MemoryStorage();
    const coach = mount(storage);
    coach.show();
    (coach.el.querySelector('input[type="checkbox"]') as HTMLInputElement).checked = false;
    coach.el.querySelector(".coach-card")!.dispatchEvent(new KeyboardEvent("keydown", { key: "Escape", bubbles: true }));
    expect(coach.open).toBe(false);
    expect(tourSeen(storage)).toBe(false);
    coach.show();
    expect(coach.open).toBe(true);
  });

  it("keeps Tab on the card, skips rings for missing targets, and survives blocked storage", () => {
    const coach = mount(blocked, [
      { ...COACH_TEXT.strip, el: boxed(50, 0, 600, 30) },
      { ...COACH_TEXT.ordersSide, el: null },
    ]);
    coach.show();
    expect(coach.el.querySelectorAll(".coach-list li")).toHaveLength(2);
    expect(coach.el.querySelectorAll(".coach-ring")).toHaveLength(1);
    const tab = () => coach.el.dispatchEvent(new KeyboardEvent("keydown", { key: "Tab", bubbles: true }));
    tab();
    expect((document.activeElement as HTMLInputElement).type).toBe("checkbox");
    tab();
    expect(document.activeElement?.textContent).toBe("Got it");
    expect(() => coach.dismiss()).not.toThrow();
    expect(coach.open).toBe(false);
  });
});
