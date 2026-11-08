// MegaMek web client - the help & controls panel. Rendered from the controls registry (controls.ts), so it lists
// exactly the controls the client has. GPLv3, part of MegaMek.
//
// A non-modal panel over the board: the game stays playable while it is open (try a key, read its line), Esc closes
// it first. Toggled by the strip's "? Help" button or ? / H; it opens at the section for the current phase.
import { h } from "../dom";
import { CONTROLS, GROUPS, groupForPhase, keysOf, type ControlDef, type ControlGroup } from "./controls";
import { parse, toNodes } from "./markup";

export const TOUCH_NOTE = "Works at phone width, but isn't touch-optimised yet — a mouse and keyboard play best.";

let panels = 0;

export class HelpPanel {
  readonly el: HTMLElement;
  /** The toggle; it lives in the guidance strip. */
  readonly button: HTMLButtonElement;
  private readonly title: HTMLElement;
  private readonly body = h("div", { class: "help-body" });
  private readonly sections = new Map<ControlGroup, HTMLElement>();
  private current: ControlGroup = "anytime";
  /** What had focus when the panel opened (the ? button, or nothing when opened with a key): focus returns there. */
  private opener: HTMLElement | null = null;

  constructor(options: { tour?: () => void } = {}) {
    const id = `help${++panels}`;
    this.title = h("h2", { id: `${id}-title`, tabindex: -1 }, "How to play");
    const close = h("button", { class: "small", "aria-label": "Close help", title: "Close (Esc)" }, "×");
    close.addEventListener("click", () => this.toggle(false));
    for (const g of GROUPS) {
      const controls = CONTROLS.filter((c) => (c.groups as readonly ControlGroup[]).includes(g.group));
      const section = h(
        "section",
        { class: "help-group", "data-group": g.group, "aria-labelledby": `${id}-${g.group}` },
        h("h3", { id: `${id}-${g.group}` }, g.title),
        g.purpose ? h("p", { class: "purpose" }, ...toNodes(parse(g.purpose))) : null,
        h("ul", { class: "controls" }, ...controls.map(row)),
      );
      this.sections.set(g.group, section);
      this.body.append(section);
    }
    const foot = h("div", { class: "help-foot" }, h("p", {}, TOUCH_NOTE));
    if (options.tour) {
      const tour = h("button", { class: "small" }, "Show the intro tour again");
      tour.addEventListener("click", () => {
        this.toggle(false);
        options.tour!();
      });
      foot.append(tour);
    }
    this.body.append(foot);
    this.el = h(
      "aside",
      { id, class: "help", role: "dialog", "aria-modal": "false", "aria-labelledby": `${id}-title`, hidden: true },
      h("header", {}, this.title, close),
      this.body,
    );
    this.button = h(
      "button",
      { class: "small help-btn", "aria-expanded": "false", "aria-controls": id, "aria-keyshortcuts": "? H", title: "Help & controls (? or H)" },
      h("span", { "aria-hidden": "true" }, "?"),
      " Help",
    );
    this.button.addEventListener("click", () => this.toggle());
  }

  get open(): boolean {
    return !this.el.hidden;
  }

  /** Marks the section for the current phase; the panel opens there. */
  setPhase(phase: string | null): void {
    const group = groupForPhase(phase);
    if (group === this.current) return;
    this.sections.get(this.current)?.classList.remove("now");
    this.current = group;
    this.sections.get(group)?.classList.add("now");
  }

  toggle(open = !this.open): void {
    if (open === this.open) return;
    this.el.hidden = !open;
    this.button.setAttribute("aria-expanded", String(open));
    if (open) {
      const active = document.activeElement;
      this.opener = active instanceof HTMLElement && active !== document.body ? active : null;
      this.sections.get(this.current)?.classList.add("now");
      const section = this.sections.get(this.current);
      // The body is the sections' offset parent (position: relative).
      this.body.scrollTop = section && this.current !== "anytime" ? section.offsetTop : 0;
      this.title.focus();
    } else if (this.el.contains(document.activeElement)) {
      // Back to the opener; opened by a key, nothing keeps focus, so Enter goes straight back to the game.
      if (this.opener?.isConnected) this.opener.focus();
      else (document.activeElement as HTMLElement).blur();
    }
  }
}

function row(c: ControlDef): HTMLElement {
  const how: Node[] = [];
  keysOf(c).forEach((k, i) => how.push(...(i ? [document.createTextNode(" / ")] : []), h("kbd", {}, k)));
  if (c.mouse) {
    if (how.length) how.push(document.createTextNode(" or "));
    how.push(...toNodes(parse(c.mouse)));
  }
  return h("li", { "data-control": c.id }, h("span", { class: "how" }, ...how), h("span", { class: "does" }, ...toNodes(parse(c.does))));
}
