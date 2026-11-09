// MegaMek web client - critical alerts (protocol 0.8): transient cards for the round's new critical events, and the
// lasting critical damage of a unit as chips. Both read the engine's data (state.events, unit.crits). GPLv3, part of
// MegaMek.
import { playerColour } from "../colours";
import { h } from "../dom";
import type { CritView, EventView, StateFrame, UnitView } from "../protocol";

export type AlertTone = "bad" | "warn" | "info";

/** Title, tone and how long the card stays (ms) per event kind. */
export const EVENT_STYLE: Readonly<Record<string, { title: string; tone: AlertTone; ms: number }>> = {
  destroyed: { title: "Unit destroyed", tone: "bad", ms: 10_000 },
  ammo: { title: "Ammo explosion", tone: "bad", ms: 10_000 },
  "pilot-killed": { title: "Pilot killed", tone: "bad", ms: 10_000 },
  crit: { title: "Critical hit", tone: "warn", ms: 7_000 },
  limb: { title: "Limb blown off", tone: "warn", ms: 8_000 },
  section: { title: "Location destroyed", tone: "warn", ms: 8_000 },
  shutdown: { title: "Shutdown", tone: "warn", ms: 8_000 },
  unconscious: { title: "Pilot unconscious", tone: "warn", ms: 8_000 },
  "pilot-hit": { title: "Pilot hit", tone: "warn", ms: 6_000 },
  crew: { title: "Crew hit", tone: "warn", ms: 6_000 },
  turret: { title: "Turret damage", tone: "warn", ms: 6_000 },
  motive: { title: "Motive damage", tone: "warn", ms: 6_000 },
  startup: { title: "Restarted", tone: "info", ms: 5_000 },
  conscious: { title: "Pilot conscious again", tone: "info", ms: 5_000 },
  // 0.9 minefields
  mine: { title: "Minefield hit", tone: "warn", ms: 8_000 },
  "mine-accident": { title: "Minefield set off", tone: "warn", ms: 8_000 },
  "mine-cleared": { title: "Minefield cleared", tone: "info", ms: 6_000 },
  "mine-found": { title: "Minefield found", tone: "info", ms: 6_000 },
};

export function eventStyle(kind: string): { title: string; tone: AlertTone; ms: number } {
  return EVENT_STYLE[kind] ?? { title: kind, tone: "warn", ms: 6_000 };
}

/**
 * Which of a frame's events are new. The first frame of a game (joining mid-round, a reload) only records what is
 * already there — old news is in the log — and replayed frames never alert.
 */
export class AlertFeed {
  private gameId: string | null = null;
  private readonly seen = new Set<string>();

  take(state: StateFrame): EventView[] {
    const events = state.events ?? [];
    const key = (e: EventView) => `${e.round}|${e.index}|${e.kind}|${e.unitId}`;
    if (state.gameId !== this.gameId) {
      this.gameId = state.gameId;
      this.seen.clear();
      for (const e of events) this.seen.add(key(e));
      return [];
    }
    const fresh = events.filter((e) => !this.seen.has(key(e)));
    for (const e of fresh) this.seen.add(key(e));
    return fresh;
  }
}

/** One alert card: what happened, to whom (owner colour), the engine's report line. */
export function alertCard(e: EventView, state: StateFrame): HTMLElement {
  const style = eventStyle(e.kind);
  const unit = e.unitId !== null ? state.units.find((u) => u.id === e.unitId) : undefined;
  return h(
    "div",
    { class: `alert tone-${style.tone}`, "data-kind": e.kind },
    h(
      "div",
      { class: "alert-title" },
      unit ? h("span", { class: "swatch", style: `background:${playerColour(state.players, unit.ownerId)}` }) : null,
      `${style.title}${unit ? ` — ${unit.name}` : ""}`,
    ),
    h("div", { class: "alert-text" }, e.text),
  );
}

/** A chip's label: "Engine ×2", "LA Lower Arm", "RA +PPC ✕", "AC/5 jammed". */
export function critLabel(c: CritView): string {
  const where = c.location ? `${c.location} ` : "";
  switch (c.kind) {
    case "weapon":
      return `${where}${c.name} ✕`;
    case "jammed":
      return `${c.name} jammed`;
    case "actuator":
      return `${where}${c.name}`;
    default:
      return c.hits > 1 ? `${c.name} ×${c.hits}` : c.name;
  }
}

/** Severity of a lasting crit, for the chip colour. */
export function critTone(c: CritView): AlertTone {
  if (c.kind === "engine" || c.kind === "gyro" || c.kind === "cockpit" || c.kind === "immobile") return "bad";
  if (c.kind === "jammed") return "info";
  return "warn";
}

/** The unit's critical damage as chips (0.8 gateways), or null when it has none. */
export function critChips(unit: UnitView): HTMLElement | null {
  const crits = unit.crits ?? [];
  if (!crits.length) return null;
  return h(
    "div",
    { class: "crits", role: "list", "aria-label": "Critical damage" },
    ...crits.map((c) => h("span", { class: `crit tone-${critTone(c)}`, role: "listitem", title: `${c.kind}: ${c.name}` }, critLabel(c))),
  );
}
