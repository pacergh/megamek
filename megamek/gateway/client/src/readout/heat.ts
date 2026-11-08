// MegaMek web client - heat readout (protocol 0.8): a gauge against the heat scale, and the heat the planned shots
// would leave the unit with. GPLv3, part of MegaMek.
//
// The numbers are the engine's (UnitView.heat, heatBuildup, heatCapacity; WeaponOption.heat). The heat scale below is
// display text only, as the Java client's heat-effects panel shows it: the server applies the scale itself
// (HeatResolver, HeatShutdownTargets). The TacOps extended scale (above 30) is not drawn.
import { h } from "../dom";
import type { UnitView } from "../protocol";

export type HeatEffectKind = "mp" | "fire" | "shutdown" | "ammo" | "auto";

/** The Total Warfare heat scale: from each heat level up, this applies. */
export const HEAT_SCALE: readonly { heat: number; effect: string; kind: HeatEffectKind }[] = [
  { heat: 5, effect: "−1 MP", kind: "mp" },
  { heat: 8, effect: "+1 to-hit", kind: "fire" },
  { heat: 10, effect: "−2 MP", kind: "mp" },
  { heat: 13, effect: "+2 to-hit", kind: "fire" },
  { heat: 14, effect: "shutdown, avoid on 4+", kind: "shutdown" },
  { heat: 15, effect: "−3 MP", kind: "mp" },
  { heat: 17, effect: "+3 to-hit", kind: "fire" },
  { heat: 18, effect: "shutdown, avoid on 6+", kind: "shutdown" },
  { heat: 19, effect: "ammo explosion, avoid on 4+", kind: "ammo" },
  { heat: 20, effect: "−4 MP", kind: "mp" },
  { heat: 22, effect: "shutdown, avoid on 8+", kind: "shutdown" },
  { heat: 23, effect: "ammo explosion, avoid on 6+", kind: "ammo" },
  { heat: 24, effect: "+4 to-hit", kind: "fire" },
  { heat: 25, effect: "−5 MP", kind: "mp" },
  { heat: 26, effect: "shutdown, avoid on 10+", kind: "shutdown" },
  { heat: 28, effect: "ammo explosion, avoid on 8+", kind: "ammo" },
  { heat: 30, effect: "automatic shutdown", kind: "auto" },
];

/** The effects in force at a heat level: the highest step of each kind. */
export function heatEffects(heat: number): string[] {
  const latest = new Map<HeatEffectKind, string>();
  for (const step of HEAT_SCALE) if (heat >= step.heat) latest.set(step.kind, step.effect);
  if (latest.has("auto")) latest.delete("shutdown");
  return [...latest.values()];
}

/** The worst thing a heat level risks, for colouring: none, MP/to-hit penalties, shutdown, ammo, automatic shutdown. */
export function heatDanger(heat: number): 0 | 1 | 2 | 3 | 4 {
  if (heat >= 30) return 4;
  if (heat >= 19) return 3;
  if (heat >= 14) return 2;
  if (heat >= 5) return 1;
  return 0;
}

/**
 * The heat the unit would carry into next turn: what it has, what this round has built up (movement, declared fire),
 * plus {@code extra} (weapons being planned), less what its sinks dissipate. Null when the unit tracks no heat.
 * An estimate: water, engine hits and other effects the end phase applies are the engine's to add.
 */
export function projectedHeat(unit: Pick<UnitView, "heat" | "heatBuildup" | "heatCapacity">, extra = 0): number | null {
  if (unit.heatCapacity === null || unit.heatCapacity === undefined) return null;
  return Math.max(0, unit.heat + (unit.heatBuildup ?? 0) + extra - unit.heatCapacity);
}

const GAUGE_MAX = 30;

/** A heat gauge with the scale's danger thresholds, current heat and (optionally) the projected end-of-turn heat. */
export function heatGauge(unit: UnitView, extra = 0): HTMLElement | null {
  const next = projectedHeat(unit, extra);
  if (next === null) return null;
  const pct = (v: number) => `${(Math.min(GAUGE_MAX, v) / GAUGE_MAX) * 100}%`;
  const ticks = [14, 19, 30].map((t) => h("span", { class: "tick", style: `left:${pct(t)}`, title: HEAT_SCALE.find((s) => s.heat === t)!.effect }));
  const now = heatEffects(unit.heat);
  const buildup = unit.heatBuildup ?? 0;
  const text =
    `${unit.heat} now` +
    (buildup ? ` + ${buildup} this round` : "") +
    (extra ? ` + ${extra} planned` : "") +
    ` − ${unit.heatCapacity} sunk → about ${next} next turn`;
  return h(
    "div",
    { class: "heat-gauge" },
    h(
      "div",
      {
        class: `heat-bar danger-${heatDanger(unit.heat)}`,
        role: "meter",
        "aria-label": "Heat",
        "aria-valuenow": unit.heat,
        "aria-valuemin": 0,
        "aria-valuemax": GAUGE_MAX,
      },
      h("span", { class: "fill", style: `width:${pct(unit.heat)}` }),
      next !== unit.heat ? h("span", { class: `next danger-${heatDanger(next)}`, style: `left:${pct(next)}`, title: `About ${next} next turn` }) : null,
      ...ticks,
    ),
    h("div", { class: "heat-text" }, text),
    now.length ? h("div", { class: "heat-effects" }, `Now: ${now.join(" · ")}`) : null,
    heatDanger(next) >= 2 ? h("div", { class: `heat-warn danger-${heatDanger(next)}` }, `At ${next}: ${heatEffects(next).filter((e) => /shutdown|ammo/.test(e)).join(" · ")}`) : null,
  );
}
