// MegaMek spectator client - draws the static board (terrain, elevation, grid, labels) to an offscreen canvas.
// GPLv3, part of MegaMek.
//
// The board only changes when the map changes, so it is rendered once into a cached bitmap and blitted under the
// units every frame; the per-frame cost is one drawImage regardless of board size.
import { HEX_EDGES, HEX_H, HEX_POLY, HEX_W, boardPixelSize, hexLabel, hexTopLeft, neighbor } from "./hex";
import type { BoardView, HexView } from "./protocol";
import { exitDirections, hexStyle, parseExits, type HexStyle } from "./terrain";

/** Largest cached bitmap edge / area; very large boards are cached at a lower resolution. */
const MAX_EDGE = 8192;
const MAX_AREA = 48_000_000;

export interface BoardLayer {
  canvas: HTMLCanvasElement;
  /** Bitmap pixels per board pixel. */
  resolution: number;
  width: number;
  height: number;
  signature: string;
}

/** Cheap content hash so identical boards in consecutive state frames are not re-rendered. */
export function boardSignature(board: BoardView): string {
  let h = 2166136261;
  const mixIn = (s: string) => {
    for (let i = 0; i < s.length; i++) {
      h ^= s.charCodeAt(i);
      h = Math.imul(h, 16777619);
    }
  };
  mixIn(`${board.id}|${board.name}|${board.width}x${board.height}`);
  for (const hex of board.hexes) mixIn(`${hex.x},${hex.y},${hex.elevation},${hex.terrain.join(";")}`);
  return `${board.width}x${board.height}:${(h >>> 0).toString(16)}`;
}

export function renderBoardLayer(board: BoardView, preferredResolution: number): BoardLayer {
  const size = boardPixelSize(board.width, board.height);
  let resolution = Math.min(preferredResolution, MAX_EDGE / size.width, MAX_EDGE / size.height);
  resolution = Math.min(resolution, Math.sqrt(MAX_AREA / (size.width * size.height)));
  const canvas = document.createElement("canvas");
  canvas.width = Math.ceil(size.width * resolution);
  canvas.height = Math.ceil(size.height * resolution);
  const ctx = canvas.getContext("2d")!;
  ctx.scale(resolution, resolution);

  const byCoord = new Map<number, HexView>();
  const key = (x: number, y: number) => y * 10000 + x;
  for (const hex of board.hexes) byCoord.set(key(hex.x, hex.y), hex);

  const styles = new Map<HexView, HexStyle>();
  for (const hex of board.hexes) styles.set(hex, hexStyle(hex));

  // Pass 1: fills and overlays.
  for (const hex of board.hexes) {
    const tl = hexTopLeft(hex.x, hex.y);
    const style = styles.get(hex)!;
    ctx.save();
    ctx.translate(tl.x, tl.y);
    hexPath(ctx);
    ctx.fillStyle = style.fill;
    ctx.fill();
    ctx.clip();
    drawOverlays(ctx, style, hex.x, hex.y);
    ctx.restore();
  }

  // Pass 1b: roads and bridges, along the engine's exits (protocol 0.2), exactly where the Java client draws them.
  // Without exits on the wire (an older gateway), fall back to MegaMek's automatic-exit rule: connect towards each
  // neighbour that also has road, bridge or pavement.
  const linkable = (hex: HexView | undefined) =>
    !!hex && hex.terrain.some((t) => t.startsWith("road:") || t.startsWith("bridge:") || t.startsWith("pavement:"));
  for (const hex of board.hexes) {
    const style = styles.get(hex)!;
    const road = style.overlays.includes("road");
    const bridge = style.overlays.includes("bridge");
    if (!road && !bridge) continue;
    const exits = parseExits(hex.terrain).get(bridge ? "bridge" : "road");
    const dirs = exits !== undefined ? exitDirections(exits) : guessDirections(hex);
    const tl = hexTopLeft(hex.x, hex.y);
    ctx.save();
    ctx.translate(tl.x, tl.y);
    hexPath(ctx);
    ctx.clip();
    drawLinks(ctx, dirs, bridge ? "bridge" : "road");
    ctx.restore();
  }

  function guessDirections(hex: HexView): number[] {
    const dirs: number[] = [];
    for (let dir = 0; dir < 6; dir++) {
      const n = neighbor(hex.x, hex.y, dir);
      if (linkable(byCoord.get(key(n.x, n.y)))) dirs.push(dir);
    }
    return dirs;
  }


  // Pass 2: grid.
  ctx.lineWidth = 1;
  ctx.strokeStyle = "rgba(20, 24, 16, 0.28)";
  for (const hex of board.hexes) {
    const tl = hexTopLeft(hex.x, hex.y);
    ctx.save();
    ctx.translate(tl.x + 0.5, tl.y + 0.5);
    hexPath(ctx);
    ctx.stroke();
    ctx.restore();
  }

  // Pass 3: contour lines on every side where the level drops, thicker for bigger drops (cliffs read at a glance).
  ctx.lineCap = "round";
  for (const hex of board.hexes) {
    const tl = hexTopLeft(hex.x, hex.y);
    for (let dir = 0; dir < 6; dir++) {
      const n = neighbor(hex.x, hex.y, dir);
      const other = byCoord.get(key(n.x, n.y));
      if (!other || other.elevation >= hex.elevation) continue;
      const drop = hex.elevation - other.elevation;
      const [[ax, ay], [bx, by]] = HEX_EDGES[dir]!;
      ctx.beginPath();
      ctx.moveTo(tl.x + ax, tl.y + ay);
      ctx.lineTo(tl.x + bx, tl.y + by);
      ctx.strokeStyle = drop >= 3 ? "rgba(48, 26, 10, 0.95)" : "rgba(60, 38, 16, 0.75)";
      ctx.lineWidth = Math.min(1.5 + drop * 1.25, 7);
      ctx.stroke();
    }
  }

  // Pass 3b: cliffs. A cliff_top's exits name the hex sides that are sheer (TO:AR p.39); draw them as a heavy
  // toothed edge the way the Java client marks them.
  for (const hex of board.hexes) {
    const exits = parseExits(hex.terrain).get("cliff_top");
    if (!exits) continue;
    const tl = hexTopLeft(hex.x, hex.y);
    for (const dir of exitDirections(exits)) {
      const [[ax, ay], [bx, by]] = HEX_EDGES[dir]!;
      ctx.beginPath();
      ctx.moveTo(tl.x + ax, tl.y + ay);
      ctx.lineTo(tl.x + bx, tl.y + by);
      ctx.strokeStyle = "rgba(30, 16, 6, 0.95)";
      ctx.lineWidth = 6;
      ctx.stroke();
      // Teeth pointing down the cliff.
      const steps = 4;
      const nx = -(by - ay);
      const ny = bx - ax;
      const len = Math.hypot(nx, ny) || 1;
      // (nx, ny) points into the hex for HEX_POLY's winding; the teeth point out of it.
      const ox = -(nx / len) * 7;
      const oy = -(ny / len) * 7;
      ctx.beginPath();
      for (let i = 0; i <= steps; i++) {
        const px = tl.x + ax + ((bx - ax) * i) / steps;
        const py = tl.y + ay + ((by - ay) * i) / steps;
        ctx.moveTo(px, py);
        ctx.lineTo(px + ox, py + oy);
      }
      ctx.lineWidth = 2;
      ctx.stroke();
    }
  }

  // Pass 4: labels — MegaMek-style 1-based hex number at the top, level/depth/building badges at the bottom.
  ctx.textAlign = "center";
  ctx.textBaseline = "top";
  for (const hex of board.hexes) {
    const tl = hexTopLeft(hex.x, hex.y);
    const style = styles.get(hex)!;
    const dark = isDark(style.fill);
    ctx.font = "9px ui-monospace, SFMono-Regular, Menlo, monospace";
    ctx.fillStyle = dark ? "rgba(255,255,255,0.55)" : "rgba(0,0,0,0.5)";
    ctx.fillText(hexLabel(hex.x, hex.y), tl.x + HEX_W / 2, tl.y + 3);
    if (style.badges.length) {
      ctx.font = "bold 10px system-ui, sans-serif";
      ctx.textBaseline = "bottom";
      ctx.fillStyle = dark ? "rgba(255,255,255,0.85)" : "rgba(0,0,0,0.72)";
      ctx.fillText(style.badges.join(" "), tl.x + HEX_W / 2, tl.y + HEX_H - 4);
      ctx.textBaseline = "top";
    }
  }

  return { canvas, resolution, width: size.width, height: size.height, signature: boardSignature(board) };
}

export function hexPath(ctx: CanvasRenderingContext2D): void {
  ctx.beginPath();
  for (const [x, y] of HEX_POLY) ctx.lineTo(x, y);
  ctx.closePath();
}

function isDark(colour: string): boolean {
  const m = /rgb\((\d+),(\d+),(\d+)\)/.exec(colour);
  let r: number, g: number, b: number;
  if (m) [r, g, b] = [Number(m[1]), Number(m[2]), Number(m[3])];
  else {
    const n = parseInt(colour.slice(1), 16);
    [r, g, b] = [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  return 0.299 * r + 0.587 * g + 0.114 * b < 110;
}

/** Road or bridge strips from the hex centre to the middle of each connected side (a pad when unconnected). */
function drawLinks(ctx: CanvasRenderingContext2D, dirs: number[], kind: "road" | "bridge"): void {
  const cx = HEX_W / 2;
  const cy = HEX_H / 2;
  const width = kind === "bridge" ? 18 : 14;
  const strip = (colour: string, w: number) => {
    ctx.strokeStyle = colour;
    ctx.lineWidth = w;
    ctx.lineCap = "round";
    ctx.beginPath();
    if (dirs.length === 0) {
      ctx.moveTo(cx - 10, cy);
      ctx.lineTo(cx + 10, cy);
    }
    for (const dir of dirs) {
      const [[ax, ay], [bx, by]] = HEX_EDGES[dir]!;
      // Run a little past the side so neighbouring strips overlap seamlessly.
      const mx = (ax + bx) / 2;
      const my = (ay + by) / 2;
      ctx.moveTo(cx, cy);
      ctx.lineTo(cx + (mx - cx) * 1.15, cy + (my - cy) * 1.15);
    }
    ctx.stroke();
  };
  if (kind === "bridge") {
    strip("rgba(50, 32, 14, 0.9)", width + 3);
    strip("#8a6236", width);
    // Planks across the deck.
    ctx.setLineDash([2, 4]);
    strip("rgba(55, 36, 16, 0.65)", width - 4);
    ctx.setLineDash([]);
  } else {
    strip("rgba(80, 72, 58, 0.55)", width + 2);
    strip("#a99f86", width);
  }
}

/** Deterministic per-hex pseudo-random numbers so overlays look the same on every redraw. */
function rng(x: number, y: number): () => number {
  let s = (Math.imul(x + 1, 73856093) ^ Math.imul(y + 1, 19349663)) >>> 0;
  return () => {
    s = (Math.imul(s, 1664525) + 1013904223) >>> 0;
    return s / 4294967296;
  };
}

function drawOverlays(ctx: CanvasRenderingContext2D, style: HexStyle, x: number, y: number): void {
  const rand = rng(x, y);
  const cx = HEX_W / 2;
  const cy = HEX_H / 2;
  for (const overlay of style.overlays) {
    const level = style.levels[overlay] ?? 1;
    switch (overlay) {
      case "trees":
      case "jungle": {
        const count = 4 + Math.min(level, 3) * 3;
        for (let i = 0; i < count; i++) {
          const tx = 14 + rand() * 56;
          const ty = 14 + rand() * 44;
          const r = 5 + rand() * 3;
          ctx.beginPath();
          ctx.arc(tx, ty, r, 0, Math.PI * 2);
          ctx.fillStyle = overlay === "jungle" ? "rgba(20, 60, 30, 0.55)" : "rgba(22, 48, 16, 0.5)";
          ctx.fill();
          ctx.beginPath();
          ctx.arc(tx - r * 0.3, ty - r * 0.3, r * 0.45, 0, Math.PI * 2);
          ctx.fillStyle = "rgba(170, 200, 120, 0.25)";
          ctx.fill();
        }
        break;
      }
      case "rough":
      case "rubble": {
        ctx.fillStyle = overlay === "rubble" ? "rgba(60, 55, 50, 0.6)" : "rgba(70, 52, 30, 0.55)";
        for (let i = 0; i < 18; i++) {
          const s = 1.5 + rand() * 2.5;
          ctx.fillRect(10 + rand() * 64, 10 + rand() * 52, s, s);
        }
        break;
      }
      case "water":
      case "rapids": {
        ctx.strokeStyle = overlay === "rapids" ? "rgba(255,255,255,0.6)" : "rgba(255,255,255,0.22)";
        ctx.lineWidth = overlay === "rapids" ? 1.5 : 1;
        const rows = overlay === "rapids" ? 5 : 3;
        for (let i = 0; i < rows; i++) {
          const wy = 18 + i * (40 / rows) + rand() * 4;
          ctx.beginPath();
          for (let wx = 12; wx <= 72; wx += 4) ctx.lineTo(wx, wy + Math.sin(wx / 5 + i) * 2);
          ctx.stroke();
        }
        break;
      }
      case "ice": {
        ctx.strokeStyle = "rgba(255,255,255,0.7)";
        ctx.lineWidth = 1;
        for (let i = 0; i < 3; i++) {
          ctx.beginPath();
          ctx.moveTo(10 + rand() * 64, 10 + rand() * 52);
          ctx.lineTo(10 + rand() * 64, 10 + rand() * 52);
          ctx.stroke();
        }
        break;
      }
      case "swamp": {
        ctx.strokeStyle = "rgba(30, 45, 25, 0.6)";
        ctx.lineWidth = 1.2;
        for (let i = 0; i < 7; i++) {
          const sx = 14 + rand() * 52;
          const sy = 16 + rand() * 42;
          ctx.beginPath();
          ctx.moveTo(sx, sy);
          ctx.lineTo(sx + 9, sy);
          ctx.moveTo(sx + 4, sy);
          ctx.lineTo(sx + 2, sy - 5);
          ctx.moveTo(sx + 5, sy);
          ctx.lineTo(sx + 7, sy - 5);
          ctx.stroke();
        }
        break;
      }
      case "fields": {
        ctx.strokeStyle = "rgba(110, 95, 30, 0.35)";
        ctx.lineWidth = 2;
        for (let d = -HEX_H; d < HEX_W; d += 8) {
          ctx.beginPath();
          ctx.moveTo(d, HEX_H);
          ctx.lineTo(d + HEX_H, 0);
          ctx.stroke();
        }
        break;
      }
      case "pavement": {
        ctx.strokeStyle = "rgba(60, 60, 55, 0.18)";
        ctx.lineWidth = 1;
        for (let gx = 6; gx < HEX_W; gx += 12) {
          ctx.beginPath();
          ctx.moveTo(gx, 0);
          ctx.lineTo(gx, HEX_H);
          ctx.stroke();
        }
        break;
      }
      case "building": {
        const w = 40;
        const h = 32;
        ctx.fillStyle = "#7a766e";
        ctx.fillRect(cx - w / 2, cy - h / 2, w, h);
        ctx.fillStyle = "rgba(255,255,255,0.18)";
        ctx.fillRect(cx - w / 2, cy - h / 2, w, 5);
        ctx.strokeStyle = "#3a3833";
        ctx.lineWidth = 1.5;
        ctx.strokeRect(cx - w / 2, cy - h / 2, w, h);
        break;
      }
      case "fuel_tank": {
        ctx.fillStyle = "#b9ad7a";
        ctx.strokeStyle = "#4d4630";
        ctx.lineWidth = 1.5;
        ctx.beginPath();
        ctx.arc(cx, cy, 15, 0, Math.PI * 2);
        ctx.fill();
        ctx.stroke();
        break;
      }
      case "fortified": {
        ctx.strokeStyle = "rgba(50, 40, 30, 0.8)";
        ctx.lineWidth = 3;
        ctx.setLineDash([4, 3]);
        ctx.beginPath();
        ctx.arc(cx, cy, 24, 0, Math.PI * 2);
        ctx.stroke();
        ctx.setLineDash([]);
        break;
      }
      case "impassable": {
        ctx.strokeStyle = "rgba(255,255,255,0.35)";
        ctx.lineWidth = 3;
        ctx.beginPath();
        ctx.moveTo(cx - 14, cy - 14);
        ctx.lineTo(cx + 14, cy + 14);
        ctx.moveTo(cx + 14, cy - 14);
        ctx.lineTo(cx - 14, cy + 14);
        ctx.stroke();
        break;
      }
      case "magma": {
        ctx.strokeStyle = "rgba(255, 150, 40, 0.8)";
        ctx.lineWidth = 1.5;
        for (let i = 0; i < 4; i++) {
          ctx.beginPath();
          ctx.moveTo(10 + rand() * 64, 10 + rand() * 52);
          ctx.lineTo(10 + rand() * 64, 10 + rand() * 52);
          ctx.stroke();
        }
        break;
      }
      case "fire": {
        ctx.fillStyle = "rgba(240, 90, 20, 0.85)";
        for (let i = 0; i < 3; i++) {
          const fx = cx - 14 + i * 14;
          ctx.beginPath();
          ctx.moveTo(fx - 6, cy + 10);
          ctx.quadraticCurveTo(fx, cy - 18, fx + 6, cy + 10);
          ctx.fill();
        }
        break;
      }
      case "smoke": {
        ctx.fillStyle = level >= 2 ? "rgba(70,70,70,0.55)" : "rgba(150,150,150,0.45)";
        for (let i = 0; i < 5; i++) {
          ctx.beginPath();
          ctx.arc(18 + rand() * 48, 18 + rand() * 36, 9 + rand() * 6, 0, Math.PI * 2);
          ctx.fill();
        }
        break;
      }
    }
  }
}
