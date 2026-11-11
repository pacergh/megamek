// MegaMek web client - the combat readout up front (the Solaris VII play-UI run, D3): each side's initiative roll at
// the top of the round, every hit as damage → location → what the engine said was left there, and a prominent heat
// warning on any unit at the engine's shutdown, ammunition or automatic-shutdown heat. GPLv3, part of MegaMek.
//
// Display only. Every number is the engine's, from the state frame: `initiative` (0.8), `attacks` + the additive
// `hits` (0.10: the engine's "N Armor remaining" / "Armor destroyed" / "N Internal Structure remaining" /
// "SECTION DESTROYED" report lines), and the additive `heatRisks` (0.10: HeatShutdownTargets' thresholds and Avoid
// number). Nothing here applies a rule; a value the engine didn't report is shown as not reported.
import { h } from "../dom";
import type { HeatRiskView, HitView, StateFrame, UnitView } from "../protocol";
import { teamName } from "./turns";

export interface InitiativeRow {
  name: string;
  /** The deciding roll (dice + bonus), and the engine's own rendering ("11[9+2]"). */
  roll: number | null;
  text: string;
  won: boolean;
}

/** Each side's (or, with individual initiative, each unit's) roll this round, winner first. Empty before any roll. */
export function initiativeRows(state: StateFrame): InitiativeRow[] {
  const teams = state.initiative ?? [];
  return teams.map((t) => ({
    name: teamName(t, state.players, state.units),
    roll: t.rolls.length ? t.rolls[t.rolls.length - 1]! : null,
    text: t.text,
    won: t.rank === 1,
  }));
}

export type HitTone = "armor" | "structure" | "destroyed" | "unknown";

export interface HitLine {
  attackIndex: number;
  attacker: string;
  targetId: number | null;
  target: string;
  weapon: string;
  damage: number;
  location: string;
  /** "4 armor left", "armor gone — 6 internal structure left", "Left Arm destroyed". */
  left: string;
  tone: HitTone;
}

const unitName = (units: readonly UnitView[], id: number | null | undefined, fallback = "?") => units.find((u) => u.id === id)?.name ?? fallback;

/** The location's full name on the target, when the frame names it ("Left Arm"), else the engine's abbreviation. */
function locationName(target: UnitView | undefined, abbr: string): string {
  const loc = target?.locations?.find((l) => l.abbr === abbr);
  return loc ? `${loc.name} (${abbr})` : abbr;
}

/** What the engine said was left after one hit. */
export function hitLeft(hit: HitView, locationLabel: string): { text: string; tone: HitTone } {
  if (hit.sectionDestroyed) return { text: `${locationLabel} destroyed`, tone: "destroyed" };
  if (hit.armorDestroyed) return { text: hit.internalLeft !== null ? `armor gone — ${hit.internalLeft} internal structure left` : "armor gone", tone: "structure" };
  if (hit.internal) return { text: hit.internalLeft !== null ? `${hit.internalLeft} internal structure left` : "into the internal structure", tone: "structure" };
  if (hit.armorLeft !== null) return { text: `${hit.armorLeft} armor left`, tone: "armor" };
  return { text: "armor left not reported", tone: "unknown" };
}

/** This round's hits, in report order, each tied to its attack and target. Empty for an older gateway (no `hits`). */
export function hitLines(state: StateFrame): HitLine[] {
  const hits = state.hits ?? [];
  return hits.map((hit) => {
    const attack = state.attacks.find((a) => a.index === hit.attackIndex && a.round === hit.round);
    const target = state.units.find((u) => u.id === hit.targetId);
    const label = locationName(target, hit.location);
    const left = hitLeft(hit, label);
    return {
      attackIndex: hit.attackIndex,
      attacker: unitName(state.units, attack?.attackerId),
      targetId: hit.targetId,
      target: target?.name ?? attack?.target ?? "?",
      weapon: attack?.weapon ?? "attack",
      damage: hit.damage,
      location: label,
      left: left.text,
      tone: left.tone,
    };
  });
}

/** The hits a unit took this round. */
export function hitsOn(state: StateFrame, unitId: number): HitLine[] {
  return hitLines(state).filter((l) => l.targetId === unitId);
}

export interface HeatWarning {
  unitId: number;
  name: string;
  level: HeatRiskView["level"];
  text: string;
}

/** The engine's heat risks, worded: shutdown risk (avoid on N+), ammunition risk, automatic shutdown. */
export function heatWarnings(state: StateFrame): HeatWarning[] {
  return (state.heatRisks ?? []).map((r) => {
    const name = unitName(state.units, r.unitId);
    const avoid = r.shutdownAvoid !== null ? ` — avoid shutdown on ${r.shutdownAvoid}+` : "";
    const text =
      r.level === "auto"
        ? `heat ${r.heat}: automatic shutdown (${r.autoShutdownHeat}+)`
        : r.level === "ammo"
          ? `heat ${r.heat}: ammunition may explode (${r.ammoRiskHeat}+)${avoid}`
          : `heat ${r.heat}: shutdown risk (${r.firstShutdownHeat}+)${avoid}`;
    return { unitId: r.unitId, name, level: r.level, text: r.shutdown ? `${text} · shut down` : text };
  });
}

/** The heat warning for one unit, if it is at risk. */
export function heatWarningFor(state: StateFrame, unitId: number): HeatWarning | null {
  return heatWarnings(state).find((w) => w.unitId === unitId) ?? null;
}

const MAX_HITS = 6;

/** The readout bar over the board: initiative, the round's latest hits, heat warnings. Null when there is nothing yet. */
export function combatReadout(state: StateFrame): HTMLElement | null {
  const init = initiativeRows(state);
  const hits = hitLines(state);
  const heat = heatWarnings(state);
  if (!init.length && !hits.length && !heat.length) return null;
  return h(
    "div",
    { class: "combat-readout-inner" },
    init.length
      ? h(
          "div",
          { class: "readout-row initiative", "data-readout": "initiative" },
          h("b", {}, `Round ${state.round} initiative`),
          ...init.map((r) =>
            h("span", { class: `init-roll${r.won ? " won" : ""}`, title: `The engine's roll: ${r.text}` }, `${r.won ? "★ " : ""}${r.name} ${r.roll ?? "–"}`, h("small", {}, ` ${r.text}`)),
          ),
          init.length > 1 ? h("span", { class: "init-note" }, `${init[init.length - 1]!.name} moves first`) : null,
        )
      : null,
    heat.length
      ? h(
          "div",
          { class: "readout-row heat", "data-readout": "heat", role: "alert" },
          ...heat.map((w) => h("span", { class: `heat-warning ${w.level}`, "data-unit": w.unitId }, h("span", { "aria-hidden": "true" }, "🔥 "), h("b", {}, w.name), ` ${w.text}`)),
        )
      : null,
    hits.length
      ? h(
          "div",
          { class: "readout-row hits", "data-readout": "hits" },
          h("b", {}, "Hits"),
          ...hits.slice(-MAX_HITS).map((l) =>
            h("span", { class: `hit-line ${l.tone}` }, `${l.attacker} → ${l.target}: ${l.weapon}, ${l.damage} to ${l.location} — ${l.left}`),
          ),
          hits.length > MAX_HITS ? h("small", {}, ` (+${hits.length - MAX_HITS} more in the unit panels and the log)`) : null,
        )
      : null,
  );
}

/** For the unit panel: the unit's heat warning and the hits it took this round. */
export function unitCombatSection(state: StateFrame, unitId: number): HTMLElement[] {
  const out: HTMLElement[] = [];
  const warn = heatWarningFor(state, unitId);
  if (warn) out.push(h("div", { class: `heat-warning ${warn.level}`, role: "alert", "data-unit": unitId }, h("span", { "aria-hidden": "true" }, "🔥 "), `Overheating — ${warn.text}`));
  const hits = hitsOn(state, unitId);
  if (hits.length) {
    out.push(h("div", { class: "attacks-title" }, "Hits taken this round"));
    out.push(h("ul", { class: "hit-list" }, ...hits.map((l) => h("li", { class: `hit-line ${l.tone}` }, `${l.weapon} (${l.attacker}): ${l.damage} to ${l.location} — ${l.left}`))));
  }
  return out;
}
