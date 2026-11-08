// MegaMek spectator client - geometry tests against MegaMek's own formulas. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import {
  HEX_EDGES,
  HEX_H,
  HEX_POLY,
  HEX_W,
  HEX_WC,
  boardPixelSize,
  facingVector,
  hexAt,
  hexCenter,
  hexLabel,
  hexTopLeft,
  neighbor,
} from "../src/hex";

// Straight ports of the Java so the tests compare against MegaMek, not against our own rewrite.
// BoardView.getHexLocation (scale 1, ignoring elevation offset):
const javaHexLocation = (x: number, y: number) => ({ x: x * HEX_WC, y: y * HEX_H + ((x & 1) === 1 ? HEX_H / 2 : 0) });
// Coords.xInDir / yInDir (Java int division truncates toward zero; all operands here are non-negative):
const javaXInDir = (x: number, dir: number, d: number) => ([1, 2].includes(dir) ? x + d : [4, 5].includes(dir) ? x - d : x);
const javaYInDir = (x: number, y: number, dir: number, d: number) => {
  switch (dir) {
    case 0:
      return y - d;
    case 1:
    case 5:
      return y - Math.trunc((d + 1 - (x & 1)) / 2);
    case 2:
    case 4:
      return y + Math.trunc((d + (x & 1)) / 2);
    default:
      return y + d;
  }
};

describe("MegaMek hex geometry", () => {
  it("uses BoardView's constants", () => {
    expect([HEX_W, HEX_H, HEX_WC]).toEqual([84, 72, 63]);
    expect(HEX_POLY).toHaveLength(8);
  });

  it("places hexes like BoardView.getHexLocation", () => {
    for (let x = 0; x < 20; x++) for (let y = 0; y < 20; y++) expect(hexTopLeft(x, y)).toEqual(javaHexLocation(x, y));
    expect(hexCenter(0, 0)).toEqual({ x: 42, y: 36 });
    expect(hexCenter(1, 0)).toEqual({ x: 105, y: 72 }); // odd column half a hex lower
  });

  it("sizes the board like BoardView", () => {
    expect(boardPixelSize(16, 17)).toEqual({ width: 16 * 63 + 21, height: 17 * 72 + 36 });
  });

  it("finds neighbours like Coords.xInDir/yInDir", () => {
    for (let x = 2; x < 10; x++) {
      for (let y = 2; y < 10; y++) {
        for (let dir = 0; dir < 6; dir++) {
          expect(neighbor(x, y, dir)).toEqual({ x: javaXInDir(x, dir, 1), y: javaYInDir(x, y, dir, 1) });
        }
      }
    }
  });

  it("neighbours are adjacent on screen in the right compass direction", () => {
    for (const x of [4, 5]) {
      const c = hexCenter(x, 6);
      const compass = [0, 1, 2, 3, 4, 5].map((dir) => {
        const n = neighbor(x, 6, dir);
        const nc = hexCenter(n.x, n.y);
        // Centre distance is 72 (N/S) or ~72.5 (diagonals) in the 84x72 geometry.
        expect(Math.hypot(nc.x - c.x, nc.y - c.y)).toBeLessThan(73);
        return Math.round((Math.atan2(nc.x - c.x, -(nc.y - c.y)) * 180) / Math.PI);
      });
      expect(compass).toEqual([0, 60, 120, 180, -120, -60]);
    }
  });

  it("facing 0 is north, clockwise", () => {
    const n = facingVector(0);
    expect(n.x).toBeCloseTo(0);
    expect(n.y).toBeCloseTo(-1);
    expect(facingVector(1).x).toBeGreaterThan(0);
    expect(facingVector(1).y).toBeLessThan(0);
    expect(facingVector(3).y).toBeCloseTo(1);
    expect(facingVector(4).x).toBeLessThan(0);
  });

  it("edges sit between neighbouring centres", () => {
    for (let dir = 0; dir < 6; dir++) {
      const [[ax, ay], [bx, by]] = HEX_EDGES[dir]!;
      const mid = { x: (ax + bx) / 2 - HEX_W / 2, y: (ay + by) / 2 - HEX_H / 2 };
      const v = facingVector(dir);
      // HEX_POLY is in pixel indices (0..83 x 0..71), so midpoints are up to a pixel off-centre; compare directions.
      const len = Math.hypot(mid.x, mid.y);
      expect((mid.x / len) * v.x + (mid.y / len) * v.y).toBeGreaterThan(0.999);
    }
  });

  it("hit-tests every hex centre and hexes' interiors back to themselves", () => {
    for (let x = 0; x < 16; x++) {
      for (let y = 0; y < 17; y++) {
        const c = hexCenter(x, y);
        expect(hexAt(c.x, c.y, 16, 17)).toEqual({ x, y });
        expect(hexAt(c.x - 30, c.y, 16, 17)).toEqual({ x, y });
        expect(hexAt(c.x + 30, c.y - 20, 16, 17)).toEqual({ x, y });
      }
    }
    expect(hexAt(-5, 10, 16, 17)).toBeNull();
    expect(hexAt(5000, 10, 16, 17)).toBeNull();
  });

  it("labels hexes 1-based like the Java client", () => {
    expect(hexLabel(3, 11)).toBe("0412");
  });
});
