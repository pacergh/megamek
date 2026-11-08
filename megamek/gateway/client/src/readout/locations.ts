// MegaMek web client - per-location damage readout (protocol 0.8): a paper doll for 'Meks, a table for everything
// else. Every number is the engine's (UnitView.locations); this only lays them out and colours them. GPLv3, part of
// MegaMek.
import { h } from "../dom";
import type { LocationView, UnitView } from "../protocol";

/** Doll layouts by the engine's location abbreviations: grid rows of cells, "" = empty. */
const LAYOUTS: Readonly<Record<string, readonly (readonly string[])[]>> = {
  biped: [
    ["", "", "HD", "", ""],
    ["LA", "LT", "CT", "RT", "RA"],
    ["", "LL", "", "RL", ""],
  ],
  tripod: [
    ["", "", "HD", "", ""],
    ["LA", "LT", "CT", "RT", "RA"],
    ["", "LL", "CL", "RL", ""],
  ],
  quad: [
    ["", "", "HD", "", ""],
    ["FLL", "LT", "CT", "RT", "FRL"],
    ["RLL", "", "", "", "RRL"],
  ],
};

/** Which doll fits the unit's locations, or null. As MegaMek's unit display and the record sheet: left on the left. */
export function dollLayout(locations: readonly LocationView[]): keyof typeof LAYOUTS | null {
  const have = new Set(locations.map((l) => l.abbr));
  for (const name of ["tripod", "quad", "biped"] as const) {
    const cells = LAYOUTS[name]!.flat().filter(Boolean);
    if (cells.length === have.size && cells.every((c) => have.has(c))) return name;
  }
  return null;
}

/** 0..1: how intact the location is (armor front + rear, then structure); 0 when destroyed. */
export function locationHealth(l: LocationView): number {
  if (l.destroyed) return 0;
  const armorMax = l.armorMax + (l.rearMax ?? 0);
  const armor = l.armor + (l.rear ?? 0);
  const structure = l.internalMax > 0 ? l.internal / l.internalMax : 1;
  // Structure damage is what matters most: armor only counts while the structure is untouched.
  if (structure < 1) return 0.33 * structure;
  return armorMax > 0 ? 0.34 + 0.66 * (armor / armorMax) : 1;
}

/** The cell colour for a health value: green intact, amber worn, orange armor gone, red structure hit, grey destroyed. */
export function healthTone(health: number, destroyed: boolean): "gone" | "is" | "low" | "mid" | "ok" {
  if (destroyed) return "gone";
  if (health < 0.34) return "is";
  if (health < 0.56) return "low";
  if (health < 0.9) return "mid";
  return "ok";
}

export function locationTitle(l: LocationView): string {
  if (l.destroyed) return `${l.name}: destroyed`;
  const rear = l.rear !== null ? `, rear ${l.rear}/${l.rearMax}` : "";
  return `${l.name}: armor ${l.armor}/${l.armorMax}${rear}, structure ${l.internal}/${l.internalMax}`;
}

/**
 * The readout for a unit: a doll when its locations fit one, else a table. {@code pick} makes the cells buttons
 * (aimed shots) — only those in {@code allowed}, when given; {@code chosen} highlights one.
 */
export function locationReadout(
  unit: UnitView,
  pick?: (abbr: string) => void,
  chosen?: string | null,
  allowed?: ReadonlySet<string>,
): HTMLElement | null {
  const locations = unit.locations ?? [];
  if (!locations.length) return null;
  const byAbbr = new Map(locations.map((l) => [l.abbr, l]));
  const layout = dollLayout(locations);
  const cell = (l: LocationView) => {
    const tone = healthTone(locationHealth(l), l.destroyed);
    const pickable = Boolean(pick) && (!allowed || allowed.has(l.abbr));
    const attrs = {
      class: `loc tone-${tone}${chosen === l.abbr ? " chosen" : ""}${pick && !pickable ? " blocked" : ""}`,
      title: locationTitle(l),
      "aria-label": locationTitle(l),
      ...(pickable ? { type: "button", "aria-pressed": String(chosen === l.abbr) } : {}),
    };
    const body = [
      h("span", { class: "ab" }, l.abbr),
      h("span", { class: "ar" }, l.destroyed ? "—" : String(l.armor)),
      l.rear !== null ? h("span", { class: "rr" }, `r${l.destroyed ? "—" : l.rear}`) : null,
      h("span", { class: "is" }, l.destroyed ? "✕" : `${l.internal}`),
    ];
    const el = pickable ? h("button", attrs, ...body) : h("div", attrs, ...body);
    if (pickable && pick && !l.destroyed) el.addEventListener("click", () => pick(l.abbr));
    return el;
  };
  if (layout) {
    return h(
      "div",
      { class: `doll doll-${layout}`, role: "group", "aria-label": "Armor and structure by location" },
      ...LAYOUTS[layout]!.flat().map((abbr) => {
        const l = abbr ? byAbbr.get(abbr) : undefined;
        return l ? cell(l) : h("div", { class: "loc void", "aria-hidden": "true" });
      }),
    );
  }
  return h(
    "div",
    { class: "doll doll-list", role: "group", "aria-label": "Armor and structure by location" },
    ...locations.map(cell),
  );
}
