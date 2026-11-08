// MegaMek spectator client - the game log: accumulates the gateway's rolling log window into a whole-game log.
// GPLv3, part of MegaMek.
//
// Each state frame carries only the previous and current round's report lines (≤150, oldest cut first). Rounds only
// ever grow, so the client keeps every round it has seen and replaces a round whenever a frame has at least as many
// lines for it; a round cut short by the 150-line cap never overwrites a longer copy.
import { h } from "./dom";
import type { StateFrame } from "./protocol";

export class GameLog {
  private gameId: string | null = null;
  readonly rounds = new Map<number, string[]>();

  /** Merges a frame's log; returns the rounds whose lines changed (and whether everything was reset). */
  update(state: StateFrame): { reset: boolean; changed: number[] } {
    let reset = false;
    if (state.gameId !== this.gameId) {
      this.gameId = state.gameId;
      this.rounds.clear();
      reset = true;
    }
    const incoming = new Map<number, string[]>();
    for (const entry of state.log) incoming.set(entry.round, [...(incoming.get(entry.round) ?? []), entry.text]);
    const changed: number[] = [];
    for (const [round, lines] of incoming) {
      const old = this.rounds.get(round);
      if (!old || (lines.length >= old.length && !sameLines(old, lines))) {
        this.rounds.set(round, lines);
        changed.push(round);
      }
    }
    return { reset, changed: changed.sort((a, b) => a - b) };
  }
}

function sameLines(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((line, i) => line === b[i]);
}

export type LineKind = "separator" | "header" | "text";

/** Recognises MegaMek's report section headers ("Movement Phase", "Initiative Phase for Round #2", "------"). */
export function lineKind(text: string): LineKind {
  if (/^[-=_]{3,}$/.test(text)) return "separator";
  if (text.length < 64 && /\bphase\b/i.test(text) && !/\b(fires|rolls|hits|misses|takes|needs)\b/i.test(text)) return "header";
  return "text";
}

/** The scrolling log panel; only rounds that changed are re-rendered. */
export class LogPanel {
  readonly section: HTMLElement;
  private readonly box = h("div", { class: "log", role: "log", "aria-live": "off" });
  private readonly roundEls = new Map<number, HTMLElement>();
  private readonly lineCount = h("span");
  private readonly log = new GameLog();

  constructor() {
    this.section = h("section", { class: "panel grow" }, h("h2", {}, "Game log", this.lineCount), this.box);
  }

  update(state: StateFrame): void {
    const { reset, changed } = this.log.update(state);
    if (reset) {
      this.box.replaceChildren();
      this.roundEls.clear();
    }
    if (!changed.length) return;
    // Follow the tail only if the reader is already at (or near) the bottom.
    const atBottom = this.box.scrollHeight - this.box.scrollTop - this.box.clientHeight < 40;
    for (const round of changed) {
      const lines = this.log.rounds.get(round)!;
      let el = this.roundEls.get(round);
      const previous = el ? el.querySelectorAll(".ln").length : 0;
      const fresh = h("div", { "data-round": round });
      lines.forEach((text, i) => {
        const kind = lineKind(text);
        if (kind === "separator") return;
        const line = h("div", { class: `ln${kind === "header" ? " hdr" : ""}${!reset && i >= previous && previous > 0 ? " new" : ""}` });
        if (kind !== "header") line.append(h("span", { class: "r" }, `R${round} `));
        line.append(text);
        fresh.append(line);
      });
      if (el) el.replaceWith(fresh);
      else this.insertRound(round, fresh);
      el = fresh;
      this.roundEls.set(round, el);
    }
    let total = 0;
    for (const lines of this.log.rounds.values()) total += lines.length;
    this.lineCount.textContent = `${this.log.rounds.size} round${this.log.rounds.size === 1 ? "" : "s"} · ${total} lines`;
    if (atBottom || reset) this.box.scrollTop = this.box.scrollHeight;
  }

  private insertRound(round: number, el: HTMLElement): void {
    const later = [...this.roundEls.entries()].filter(([r]) => r > round).sort((a, b) => a[0] - b[0])[0];
    if (later) this.box.insertBefore(el, later[1]);
    else this.box.append(el);
  }
}
