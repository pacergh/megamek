// MegaMek spectator client - player colours. GPLv3, part of MegaMek.
import type { PlayerView } from "./protocol";

/**
 * PlayerColour enum (lower-cased on the wire) -> MegaMek's default RGB from GUIPreferences
 * (setDefault(PlayerColour.PLAYER_COLOUR_*, new Color(...))), so owners look the same as in the Java client.
 */
export const PLAYER_COLOURS: Readonly<Record<string, string>> = {
  blue: "#8686bf",
  red: "#cc6666",
  green: "#87bf86",
  cyan: "#8fcccc",
  pink: "#f29dc8",
  orange: "#f2aa61",
  gray: "#bebebe",
  brown: "#98816b",
  purple: "#800080",
  turquoise: "#40e0d0",
  maroon: "#800000",
  spring_green: "#00ff7f",
  gold: "#ffd700",
  sienna: "#a0522d",
  violet: "#ee82ee",
  navy: "#000080",
  olive_drab: "#6b8e23",
  fuchsia: "#ff00ff",
  fire_brick: "#b22222",
  dark_golden_rod: "#b8860b",
  coral: "#ff7f50",
  chartreuse: "#7fff00",
  deep_purple: "#9400d3",
  yellow: "#f2f261",
};

const FALLBACK = ["#8686bf", "#cc6666", "#87bf86", "#f2aa61", "#8fcccc", "#f29dc8"];

export function playerColour(players: readonly PlayerView[], ownerId: number): string {
  const player = players.find((p) => p.id === ownerId);
  if (player && PLAYER_COLOURS[player.colour]) return PLAYER_COLOURS[player.colour]!;
  return FALLBACK[((ownerId % FALLBACK.length) + FALLBACK.length) % FALLBACK.length]!;
}

/** Relative luminance check, for picking black or white text on an owner colour. */
export function isLightColour(hex: string): boolean {
  const n = parseInt(hex.slice(1), 16);
  const r = (n >> 16) & 255;
  const g = (n >> 8) & 255;
  const b = n & 255;
  return 0.299 * r + 0.587 * g + 0.114 * b > 150;
}
