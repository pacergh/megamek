// MegaMek spectator client - terrain parsing and the board palette. GPLv3, part of MegaMek.
//
// Terrain arrives as "<name>:<level>" using MegaMek's internal names (Terrains.getName), plus "@<exits>" when the
// terrain has exits (protocol 0.2: bit d set = connects towards direction d, 0 = N, clockwise). The palette is our own flat
// tinting, not MegaMek's tile art: one fill per hex from the dominant terrain over an elevation ramp, plus a small
// overlay glyph (trees, rubble dots, water ripples, a building block, a road/bridge band).
import type { HexView } from "./protocol";

export type TerrainMap = ReadonlyMap<string, number>;

interface TerrainEntry {
  name: string;
  level: number;
  /** Exit bit mask, or undefined when the wire gave none. */
  exits: number | undefined;
}

export function parseEntry(entry: string): TerrainEntry | null {
  const at = entry.indexOf("@");
  const body = at >= 0 ? entry.slice(0, at) : entry;
  const i = body.lastIndexOf(":");
  if (i <= 0) return null;
  const level = Number(body.slice(i + 1));
  const exits = at >= 0 ? Number(entry.slice(at + 1)) : NaN;
  return {
    name: body.slice(0, i),
    level: Number.isFinite(level) ? level : 0,
    exits: Number.isInteger(exits) ? exits : undefined,
  };
}

export function parseTerrain(entries: readonly string[]): TerrainMap {
  const map = new Map<string, number>();
  for (const entry of entries) {
    const e = parseEntry(entry);
    if (e) map.set(e.name, e.level);
  }
  return map;
}

/** Terrain name -> exit bit mask, for the terrains the wire sent exits for. */
export function parseExits(entries: readonly string[]): ReadonlyMap<string, number> {
  const map = new Map<string, number>();
  for (const entry of entries) {
    const e = parseEntry(entry);
    if (e && e.exits !== undefined) map.set(e.name, e.exits);
  }
  return map;
}

/** The directions (0-5) set in an exit bit mask. */
export function exitDirections(exits: number): number[] {
  const dirs: number[] = [];
  for (let d = 0; d < 6; d++) if (exits & (1 << d)) dirs.push(d);
  return dirs;
}

/**
 * Terrains that carry no visual meaning on their own here: cosmetic fluff, the engine's automatic incline/cliff
 * markers, and attribute terrains (CF, elevation, class) that only qualify a building/bridge/fuel tank.
 */
export const IGNORED_TERRAIN = new Set([
  "ground_fluff", "fluff", "road_fluff", "bldg_fluff", "water_fluff",
  "incline_top", "incline_bottom", "incline_high_top", "incline_high_bottom", "cliff_bottom",
  "foliage_elev", "sky", "deployment_zone", "bridge_repaired",
  "bldg_cf", "bldg_elev", "bldg_basement_type", "bldg_class", "bldg_armor", "bldg_base_collapsed",
  "bridge_cf", "bridge_elev", "fuel_tank_cf", "fuel_tank_elev", "fuel_tank_magn", "arms", "legs", "metal_deposit",
]);

/** Elevation ramp for open ground (level -> colour), interpolated in between and clamped at the ends. */
const GROUND_RAMP: readonly [number, [number, number, number]][] = [
  [-6, [0x3b, 0x47, 0x2e]],
  [-2, [0x5b, 0x6c, 0x3f]],
  [0, [0x7d, 0x91, 0x55]],
  [1, [0x93, 0x9d, 0x5e]],
  [2, [0xa8, 0xa5, 0x69]],
  [3, [0xb9, 0xa9, 0x76]],
  [5, [0xc9, 0xb6, 0x8e]],
  [8, [0xdc, 0xd0, 0xb6]],
  [12, [0xee, 0xea, 0xe0]],
];

function rgb([r, g, b]: [number, number, number]): string {
  return `rgb(${Math.round(r)},${Math.round(g)},${Math.round(b)})`;
}

export function groundColour(level: number): string {
  const first = GROUND_RAMP[0]!;
  const last = GROUND_RAMP[GROUND_RAMP.length - 1]!;
  if (level <= first[0]) return rgb(first[1]);
  if (level >= last[0]) return rgb(last[1]);
  for (let i = 1; i < GROUND_RAMP.length; i++) {
    const [l1, c1] = GROUND_RAMP[i]!;
    const [l0, c0] = GROUND_RAMP[i - 1]!;
    if (level <= l1) {
      const t = (level - l0) / (l1 - l0);
      return rgb([0, 1, 2].map((k) => c0[k]! + (c1[k]! - c0[k]!) * t) as [number, number, number]);
    }
  }
  return rgb(last[1]);
}

export type Overlay =
  | "trees" | "jungle" | "rough" | "rubble" | "water" | "rapids" | "ice" | "swamp" | "building" | "fuel_tank"
  | "bridge" | "road" | "pavement" | "fire" | "smoke" | "fields" | "impassable" | "fortified" | "magma";

export interface HexStyle {
  fill: string;
  overlays: Overlay[];
  /** Density/level of the overlay feature (woods level, water depth, building height...). */
  levels: Partial<Record<Overlay, number>>;
  /** Short badges drawn in the hex: "L2", "D1", "B3", ... */
  badges: string[];
}

const WOODS = ["#5d7f3d", "#47692f", "#335324"]; // light, heavy, ultra-heavy
const JUNGLE = ["#4f7d47", "#3a6838", "#29532b"];
const WATER = ["#6f9fd0", "#4f80bb", "#3a67a3", "#2a4f86"]; // depth 0 (shallow), 1, 2, 3+

export function hexStyle(hex: HexView, terrain: TerrainMap = parseTerrain(hex.terrain)): HexStyle {
  const overlays: Overlay[] = [];
  const levels: HexStyle["levels"] = {};
  const badges: string[] = [];
  let fill = groundColour(hex.elevation);
  const add = (o: Overlay, level = 1) => {
    overlays.push(o);
    levels[o] = level;
  };
  const t = (name: string) => terrain.get(name);

  // Ground covers first (fill only), then features (fill + overlay); later rules win the fill.
  if (t("sand") !== undefined) fill = "#d2bd85";
  if (t("tundra") !== undefined) fill = "#a7b096";
  if (t("mud") !== undefined) fill = "#7d6446";
  if (t("snow") !== undefined) fill = "#e6ecef";
  if (t("pavement") !== undefined) {
    fill = "#9d9b93";
    add("pavement");
  }
  if (t("heavy_industrial") !== undefined) fill = "#85857b";
  if (t("planted_fields") !== undefined) {
    fill = "#b3ad5e";
    add("fields");
  }
  if (t("space") !== undefined) fill = "#05060a";
  if (t("swamp") !== undefined) {
    fill = "#5f6f4d";
    add("swamp", t("swamp"));
  }
  const rough = t("rough");
  if (rough !== undefined) {
    fill = mix(fill, "#8b7656", 0.55);
    add("rough", rough);
  }
  const rubble = t("rubble");
  if (rubble !== undefined) {
    fill = mix(fill, "#7d756c", 0.6);
    add("rubble", rubble);
  }
  const woods = t("woods");
  if (woods !== undefined) {
    fill = WOODS[clamp(woods, 1, 3) - 1]!;
    add("trees", woods);
  }
  const jungle = t("jungle");
  if (jungle !== undefined) {
    fill = JUNGLE[clamp(jungle, 1, 3) - 1]!;
    add("jungle", jungle);
  }
  const water = t("water");
  if (water !== undefined) {
    fill = WATER[clamp(water, 0, 3)]!;
    add("water", water);
    if (water > 0) badges.push(`D${water}`);
  }
  if (t("hazardous_liquid") !== undefined) fill = "#6f8d2e";
  if (t("rapids") !== undefined) add("rapids", t("rapids"));
  if (t("ice") !== undefined || t("black_ice") !== undefined) {
    fill = mix(fill, "#d8eef5", 0.65);
    add("ice");
  }
  const magma = t("magma");
  if (magma !== undefined) {
    fill = magma >= 2 ? "#d24a18" : "#5a3b32";
    add("magma", magma);
  }
  if (t("road") !== undefined) add("road", t("road"));
  const building = t("building");
  if (building !== undefined) {
    const height = t("bldg_elev") ?? 1;
    add("building", height);
    badges.push(`B${height}`);
  }
  if (t("fuel_tank") !== undefined) add("fuel_tank", t("fuel_tank_elev") ?? 1);
  if (t("bridge") !== undefined) {
    add("bridge", t("bridge_elev") ?? 0);
    badges.push(`Br${t("bridge_elev") ?? 0}`);
  }
  if (t("fortified") !== undefined) add("fortified");
  if (t("impassable") !== undefined) {
    fill = "#3a3a3a";
    add("impassable");
  }
  const fire = t("fire");
  if (fire !== undefined && fire > 0) add("fire", fire);
  const smoke = t("smoke");
  if (smoke !== undefined && smoke > 0) add("smoke", smoke);

  if (hex.elevation !== 0) badges.unshift(`L${hex.elevation}`);
  return { fill, overlays, levels, badges };
}

/** Human-readable terrain summary for tooltips: fluff/automatic terrain left out. */
export function describeTerrain(hex: HexView): string {
  const parts = hex.terrain
    .map(parseEntry)
    .filter((e): e is TerrainEntry => e !== null && !IGNORED_TERRAIN.has(e.name))
    .map((e) => `${e.name}:${e.level}`);
  return parts.length ? parts.join(", ") : "clear";
}

function clamp(v: number, lo: number, hi: number): number {
  return Math.max(lo, Math.min(hi, v));
}

function parseColour(c: string): [number, number, number] {
  if (c.startsWith("#")) {
    const n = parseInt(c.slice(1), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  const m = /rgb\((\d+),(\d+),(\d+)\)/.exec(c);
  return m ? [Number(m[1]), Number(m[2]), Number(m[3])] : [128, 128, 128];
}

export function mix(a: string, b: string, t: number): string {
  const ca = parseColour(a);
  const cb = parseColour(b);
  return rgb([0, 1, 2].map((k) => ca[k]! + (cb[k]! - ca[k]!) * t) as [number, number, number]);
}
