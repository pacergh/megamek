// MegaMek spectator client - hex geometry, matching MegaMek's BoardView exactly. GPLv3, part of MegaMek.
//
// MegaMek (client/ui/tileset/HexTileset, clientGUI/boardview/BoardView):
//   - hex images are HEX_W x HEX_H = 84 x 72 px (slightly wider than a regular hexagon), flat-topped
//   - columns are HEX_WC = 63 px apart; odd columns (0-based x) sit HEX_H / 2 = 36 px lower
//   - top-left of hex (x, y) = (x * 63, y * 72 + (x odd ? 36 : 0)); board size = (w * 63 + 21, h * 72 + 36)
//   - outline = BoardView.HEX_POLY
//   - directions (Coords.xInDir / yInDir): 0 = N, 1 = NE, 2 = SE, 3 = S, 4 = SW, 5 = NW (clockwise)
// All coordinates here are board pixels at scale 1; the renderer applies its camera transform on top.

export const HEX_W = 84;
export const HEX_H = 72;
export const HEX_WC = HEX_W - HEX_W / 4; // 63

/** BoardView.HEX_POLY, relative to the hex's top-left corner. */
export const HEX_POLY: readonly (readonly [number, number])[] = [
  [21, 0],
  [62, 0],
  [83, 35],
  [83, 36],
  [62, 71],
  [21, 71],
  [0, 36],
  [0, 35],
];

/**
 * The hex side facing each direction, as two HEX_POLY corners (top-left relative), for drawing contour lines
 * between hexes of different level. Index = MegaMek direction.
 */
export const HEX_EDGES: readonly (readonly [readonly [number, number], readonly [number, number]])[] = [
  [[21, 0], [62, 0]], // 0 N
  [[62, 0], [83, 35]], // 1 NE
  [[83, 36], [62, 71]], // 2 SE
  [[62, 71], [21, 71]], // 3 S
  [[21, 71], [0, 36]], // 4 SW
  [[0, 35], [21, 0]], // 5 NW
];

export interface Point {
  x: number;
  y: number;
}

export function hexTopLeft(x: number, y: number): Point {
  return { x: x * HEX_WC, y: y * HEX_H + ((x & 1) === 1 ? HEX_H / 2 : 0) };
}

export function hexCenter(x: number, y: number): Point {
  const tl = hexTopLeft(x, y);
  return { x: tl.x + HEX_W / 2, y: tl.y + HEX_H / 2 };
}

export function boardPixelSize(width: number, height: number): { width: number; height: number } {
  return { width: width * HEX_WC + HEX_W / 4, height: height * HEX_H + HEX_H / 2 };
}

/** Coords.xInDir / yInDir for distance 1. */
export function neighbor(x: number, y: number, dir: number): Point {
  const d = ((dir % 6) + 6) % 6;
  const nx = d === 1 || d === 2 ? x + 1 : d === 4 || d === 5 ? x - 1 : x;
  let ny: number;
  switch (d) {
    case 0:
      ny = y - 1;
      break;
    case 1:
    case 5:
      ny = y - ((2 - (x & 1)) >> 1);
      break;
    case 2:
    case 4:
      ny = y + ((1 + (x & 1)) >> 1);
      break;
    default:
      ny = y + 1;
  }
  return { x: nx, y: ny };
}

/**
 * Unit vector (screen space, y down) for a MegaMek facing: 0 = north, clockwise. Uses the true direction from a
 * hex centre to its neighbour's centre in MegaMek's 84x72 geometry (60.3 degrees for NE rather than 60), so a facing
 * tick points exactly at the hex the unit faces.
 */
export function facingVector(facing: number): Point {
  const n = neighbor(0, 2, facing); // x = 0 (even column); any column gives the same centre delta
  const a = hexCenter(0, 2);
  const b = hexCenter(n.x, n.y);
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const len = Math.hypot(dx, dy);
  return { x: dx / len, y: dy / len };
}

function insidePolygon(px: number, py: number): boolean {
  let inside = false;
  for (let i = 0, j = HEX_POLY.length - 1; i < HEX_POLY.length; j = i++) {
    const [xi, yi] = HEX_POLY[i]!;
    const [xj, yj] = HEX_POLY[j]!;
    if (yi > py !== yj > py && px < ((xj - xi) * (py - yi)) / (yj - yi) + xi) inside = !inside;
  }
  return inside;
}

/** The hex containing a board-pixel point (scale 1), or null when it is off the board. */
export function hexAt(px: number, py: number, width: number, height: number): Point | null {
  const col = Math.floor(px / HEX_WC);
  let best: Point | null = null;
  let bestDist = Infinity;
  // A point lies in column col or the previous one (the slanted sides overlap 21 px). Test both with the real
  // polygon, falling back to the nearest centre for points exactly on a shared edge.
  for (const x of [col - 1, col]) {
    const shift = (x & 1) === 1 ? HEX_H / 2 : 0;
    const row = Math.floor((py - shift) / HEX_H);
    for (const y of [row - 1, row, row + 1]) {
      if (x < 0 || y < 0 || x >= width || y >= height) continue;
      const tl = hexTopLeft(x, y);
      if (insidePolygon(px - tl.x, py - tl.y)) return { x, y };
      const c = hexCenter(x, y);
      const dist = Math.hypot(px - c.x, py - c.y);
      if (dist < bestDist && dist <= HEX_W / 2) {
        bestDist = dist;
        best = { x, y };
      }
    }
  }
  return best;
}

/** MegaMek's 1-based display label: x=3,y=11 -> "0412". */
export function hexLabel(x: number, y: number): string {
  return String(x + 1).padStart(2, "0") + String(y + 1).padStart(2, "0");
}
