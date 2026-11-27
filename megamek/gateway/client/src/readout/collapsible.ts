// MegaMek web client - a collapsible overlay panel. GPLv3, part of MegaMek.
//
// The combat readout sits over the board's top-right corner and grows with
// every hit and heat warning, so on a busy round it covers the ground a player
// is trying to read. This wraps such a panel in a header button that folds it
// down to that one line and back, and remembers the choice per browser
// (localStorage, like the coach marks). Storage may be blocked (private mode,
// previews): every access is wrapped, and without it the panel simply starts
// open each visit.
//
// Display only: folding a panel away changes nothing in the game.
import { h } from "../dom";

type Store = Pick<Storage, "getItem" | "setItem"> | null;

export const collapseKey = (id: string) => `mm.panel.${id}.collapsed`;

export function panelCollapsed(id: string, storage: Store): boolean {
  try {
    return storage?.getItem(collapseKey(id)) === "1";
  } catch {
    return false;
  }
}

export function rememberCollapsed(id: string, storage: Store, collapsed: boolean): void {
  try {
    storage?.setItem(collapseKey(id), collapsed ? "1" : "0");
  } catch {
    // Not fatal: the panel opens again on the next visit.
  }
}

export interface Collapsible {
  /** Put the panel's contents in here; the header is kept outside it. */
  readonly body: HTMLElement;
  readonly collapsed: boolean;
  /** A word or two shown in the header while folded, so it still says something. */
  setSummary(text: string | null): void;
  toggle(force?: boolean): void;
}

/**
 * Gives `host` a header button that folds `body` away. The caller keeps
 * rendering into `body` whether it is folded or not — folding is CSS, so a
 * panel reopens with the current frame already in it.
 */
export function collapsible(host: HTMLElement, options: { id: string; title: string; storage: Store }): Collapsible {
  const { id, title, storage } = options;
  const summary = h("span", { class: "panel-summary" });
  const caret = h("span", { class: "panel-caret", "aria-hidden": "true" });
  const button = h("button", { type: "button", class: "panel-toggle" }, h("span", { class: "panel-title" }, title), summary, caret);
  const body = h("div", { class: "panel-body" });
  host.append(button, body);

  let collapsed = false;
  const apply = () => {
    host.classList.toggle("collapsed", collapsed);
    button.setAttribute("aria-expanded", String(!collapsed));
    button.title = collapsed ? `Show ${title.toLowerCase()}` : `Hide ${title.toLowerCase()}`;
  };
  const set = (next: boolean) => {
    collapsed = next;
    apply();
    rememberCollapsed(id, storage, collapsed);
  };

  collapsed = panelCollapsed(id, storage);
  apply();
  button.addEventListener("click", () => set(!collapsed));

  return {
    body,
    get collapsed() {
      return collapsed;
    },
    setSummary(text) {
      const next = text ?? "";
      if (summary.textContent !== next) summary.textContent = next;
    },
    toggle(force) {
      set(force ?? !collapsed);
    },
  };
}
