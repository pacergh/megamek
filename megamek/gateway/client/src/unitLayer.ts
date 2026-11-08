// MegaMek spectator client - unit tokens on the board, with short movement/facing tweens. GPLv3, part of MegaMek.
import type { Layer } from "./boardCanvas";
import { isLightColour, playerColour } from "./colours";
import { facingVector, hexCenter, type Point } from "./hex";
import type { PlayerView, UnitView } from "./protocol";
import type { IconSource } from "./unitArt";
import { HEAT_COLOURS, fraction, healthColour, heatBand, isEjectedCrew, unitGlyph } from "./units";

const R = 22; // token radius in board pixels (hexes are 84 x 72)
const R_STACKED = 16;

interface Sprite {
  unit: UnitView;
  colour: string;
  radius: number;
  from: Point;
  to: Point;
  fromAngle: number;
  toAngle: number;
  start: number;
  /** Drawing order: wrecks under live units. */
  z: number;
}

export class UnitLayer implements Layer {
  private sprites = new Map<number, Sprite>();
  private selectedId: number | null = null;
  private activePlayerId: number | undefined;
  /** Tween length; kept below the playback step so a unit always arrives before the next frame. */
  tweenMs = 260;
  /** MegaMek unit icons when the gateway serves them; tokens show their glyph otherwise. */
  icons: IconSource | null = null;

  constructor(private readonly onChange: () => void) {}

  setSelected(id: number | null): void {
    this.selectedId = id;
    this.onChange();
  }

  /** Updates tokens from a new state frame; moved units glide from where they are currently drawn. */
  update(units: readonly UnitView[], players: readonly PlayerView[], boardId: number, activePlayerId: number | undefined, now: number): void {
    this.activePlayerId = activePlayerId;
    const onBoard = units.filter((u) => u.pos && !u.removed && u.boardId === boardId);
    // Stack offsets for hexes holding several units (e.g. a 'Mek and its ejected pilot).
    const byHex = new Map<string, UnitView[]>();
    for (const u of onBoard) {
      const k = `${u.pos!.x},${u.pos!.y}`;
      byHex.set(k, [...(byHex.get(k) ?? []), u]);
    }
    const next = new Map<number, Sprite>();
    for (const stack of byHex.values()) {
      stack.forEach((unit, i) => {
        const c = hexCenter(unit.pos!.x, unit.pos!.y);
        const offset = stackOffset(i, stack.length);
        const to = { x: c.x + offset.x, y: c.y + offset.y };
        const radius = (stack.length > 1 ? R_STACKED : R) * (isEjectedCrew(unit) ? 0.65 : 1);
        const toAngle = angleOf(unit.facing);
        const old = this.sprites.get(unit.id);
        let from = to;
        let fromAngle = toAngle;
        if (old) {
          const cur = current(old, now, this.tweenMs);
          from = cur.pos;
          fromAngle = cur.angle;
        }
        next.set(unit.id, {
          unit,
          colour: playerColour(players, unit.ownerId),
          radius,
          from,
          to,
          fromAngle,
          toAngle: nearestAngle(fromAngle, toAngle),
          start: now,
          z: unit.destroyed || unit.doomed ? 0 : 1,
        });
      });
    }
    this.sprites = next;
    this.onChange();
  }

  /** The topmost token under a board-pixel point. */
  unitAt(p: Point, now: number): UnitView | null {
    let best: Sprite | null = null;
    let bestDist = Infinity;
    for (const s of this.sprites.values()) {
      const pos = current(s, now, this.tweenMs).pos;
      const d = Math.hypot(p.x - pos.x, p.y - pos.y);
      if (d <= s.radius + 4 && (d < bestDist || (best && s.z > best.z))) {
        best = s;
        bestDist = d;
      }
    }
    return best?.unit ?? null;
  }

  positionOf(id: number, now: number): Point | null {
    const s = this.sprites.get(id);
    return s ? current(s, now, this.tweenMs).pos : null;
  }

  unitsInHex(x: number, y: number): UnitView[] {
    return [...this.sprites.values()].filter((s) => s.unit.pos?.x === x && s.unit.pos?.y === y).map((s) => s.unit);
  }

  animating(now: number): boolean {
    for (const s of this.sprites.values()) if (now - s.start < this.tweenMs) return true;
    return false;
  }

  draw(ctx: CanvasRenderingContext2D, scale: number, now: number): void {
    const sprites = [...this.sprites.values()].sort(
      (a, b) => a.z - b.z || Number(a.unit.id === this.selectedId) - Number(b.unit.id === this.selectedId),
    );
    const detailed = scale >= 0.5;
    for (const s of sprites) {
      const { pos, angle } = current(s, now, this.tweenMs);
      drawToken(ctx, s, pos, angle, {
        selected: s.unit.id === this.selectedId,
        canAct: s.unit.ownerId === this.activePlayerId && !s.unit.done && s.z > 0,
        detailed,
        scale,
        icon: this.icons?.image(s.unit.icon ?? null) ?? null,
      });
    }
  }
}

function stackOffset(i: number, n: number): Point {
  if (n <= 1) return { x: 0, y: 0 };
  if (n === 2) return { x: i === 0 ? -12 : 12, y: 0 };
  const a = (i / n) * Math.PI * 2 - Math.PI / 2;
  return { x: Math.cos(a) * 15, y: Math.sin(a) * 13 };
}

function angleOf(facing: number): number {
  const v = facingVector(facing);
  return Math.atan2(v.y, v.x);
}

/** Picks the representation of `to` closest to `from`, so turns go the short way round. */
function nearestAngle(from: number, to: number): number {
  let a = to;
  while (a - from > Math.PI) a -= Math.PI * 2;
  while (a - from < -Math.PI) a += Math.PI * 2;
  return a;
}

function current(s: Sprite, now: number, duration: number): { pos: Point; angle: number } {
  const t = duration <= 0 ? 1 : Math.max(0, Math.min(1, (now - s.start) / duration));
  const e = 1 - Math.pow(1 - t, 3); // ease-out cubic
  return {
    pos: { x: s.from.x + (s.to.x - s.from.x) * e, y: s.from.y + (s.to.y - s.from.y) * e },
    angle: s.fromAngle + (s.toAngle - s.fromAngle) * e,
  };
}

interface TokenOptions {
  selected: boolean;
  canAct: boolean;
  detailed: boolean;
  scale: number;
  /** The unit's loaded MegaMek icon, or null for the glyph. */
  icon: CanvasImageSource | null;
}

/**
 * MegaMek's icons are light greyscale 84 x 72 images, tinted subtractively with the owner's colour: multiplying the
 * icon over the coloured token body does the same. Clipped to the body; the 'Mek sits in the middle of the image.
 */
function drawIcon(ctx: CanvasRenderingContext2D, icon: CanvasImageSource, p: Point, r: number): void {
  const w = r * 3.2;
  const h = w * (72 / 84);
  ctx.save();
  ctx.beginPath();
  ctx.arc(p.x, p.y, r - 1.5, 0, Math.PI * 2);
  ctx.clip();
  ctx.globalCompositeOperation = "multiply";
  ctx.drawImage(icon, p.x - w / 2, p.y - h / 2, w, h);
  ctx.restore();
}

function drawToken(ctx: CanvasRenderingContext2D, s: Sprite, p: Point, angle: number, o: TokenOptions): void {
  const u = s.unit;
  const r = s.radius;
  const dead = u.destroyed || u.doomed;
  const fill = dead ? "#4a4d52" : s.colour;
  const px = 1 / Math.max(0.35, o.scale); // keeps hairlines visible when zoomed out

  // Selection / can-act rings.
  if (o.selected) {
    ctx.beginPath();
    ctx.arc(p.x, p.y, r + 6, 0, Math.PI * 2);
    ctx.strokeStyle = "#ffd75e";
    ctx.lineWidth = 3 * px;
    ctx.stroke();
  } else if (o.canAct) {
    ctx.beginPath();
    ctx.arc(p.x, p.y, r + 5, 0, Math.PI * 2);
    ctx.setLineDash([5, 4]);
    ctx.strokeStyle = "rgba(255,255,255,0.75)";
    ctx.lineWidth = 1.5 * px;
    ctx.stroke();
    ctx.setLineDash([]);
  }

  // Facing wedge: a triangle just outside the token pointing at the faced hex side.
  if (!dead) {
    const fx = Math.cos(angle);
    const fy = Math.sin(angle);
    const tip = { x: p.x + fx * (r + 9), y: p.y + fy * (r + 9) };
    const nx = -fy;
    const ny = fx;
    ctx.beginPath();
    ctx.moveTo(tip.x, tip.y);
    ctx.lineTo(p.x + fx * (r - 2) + nx * 8, p.y + fy * (r - 2) + ny * 8);
    ctx.lineTo(p.x + fx * (r - 2) - nx * 8, p.y + fy * (r - 2) - ny * 8);
    ctx.closePath();
    ctx.fillStyle = "#ffffff";
    ctx.strokeStyle = "rgba(0,0,0,0.75)";
    ctx.lineWidth = 1.2 * px;
    ctx.fill();
    ctx.stroke();
  }

  // Body.
  ctx.globalAlpha = u.done && !dead ? 0.82 : 1;
  ctx.beginPath();
  ctx.arc(p.x, p.y, r, 0, Math.PI * 2);
  ctx.fillStyle = fill;
  ctx.fill();
  ctx.lineWidth = 2 * px;
  ctx.strokeStyle = "rgba(0,0,0,0.85)";
  ctx.stroke();
  // Inner bevel.
  ctx.beginPath();
  ctx.arc(p.x, p.y, r - 3, Math.PI * 1.1, Math.PI * 1.9);
  ctx.strokeStyle = "rgba(255,255,255,0.35)";
  ctx.lineWidth = 2;
  ctx.stroke();

  // Secondary (torso/turret) facing as a short inner line when it differs from the facing.
  if (!dead && u.secondaryFacing !== u.facing) {
    const v = facingVector(u.secondaryFacing);
    ctx.beginPath();
    ctx.moveTo(p.x + v.x * r * 0.45, p.y + v.y * r * 0.45);
    ctx.lineTo(p.x + v.x * r * 0.95, p.y + v.y * r * 0.95);
    ctx.strokeStyle = "rgba(0,0,0,0.7)";
    ctx.lineWidth = 3;
    ctx.stroke();
  }

  // Icon, or the glyph when there is none (art off, no file, not loaded yet).
  if (o.icon) {
    drawIcon(ctx, o.icon, p, r);
  } else {
    const light = isLightColour(fill);
    ctx.fillStyle = light ? "#15181c" : "#ffffff";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    const glyph = unitGlyph(u);
    ctx.font = `700 ${Math.round(r * (glyph.length > 1 ? 0.62 : 0.85))}px system-ui, sans-serif`;
    ctx.fillText(glyph, p.x, p.y + 1);
  }
  ctx.globalAlpha = 1;

  if (dead) {
    ctx.strokeStyle = "#e2604f";
    ctx.lineWidth = 3;
    const k = r * 0.6;
    ctx.beginPath();
    ctx.moveTo(p.x - k, p.y - k);
    ctx.lineTo(p.x + k, p.y + k);
    ctx.moveTo(p.x + k, p.y - k);
    ctx.lineTo(p.x - k, p.y + k);
    ctx.stroke();
    return;
  }

  // Status pips on the left: shutdown / prone.
  const pips: string[] = [];
  if (u.shutdown) pips.push("SD");
  if (u.prone) pips.push("PR");
  pips.forEach((label, i) => {
    const bx = p.x - r - 6;
    const by = p.y - r + 4 + i * 13;
    ctx.fillStyle = "#e0b34a";
    ctx.fillRect(bx - 9, by - 6, 18, 12);
    ctx.fillStyle = "#15181c";
    ctx.font = "700 8px system-ui, sans-serif";
    ctx.fillText(label, bx, by + 0.5);
  });

  // Heat badge, top right (only when warm at all).
  if (u.heat > 0) {
    const hx = p.x + r * 0.78;
    const hy = p.y - r * 0.78;
    ctx.beginPath();
    ctx.arc(hx, hy, 8, 0, Math.PI * 2);
    ctx.fillStyle = "#15181c";
    ctx.fill();
    ctx.lineWidth = 1.5;
    ctx.strokeStyle = HEAT_COLOURS[heatBand(u.heat)];
    ctx.stroke();
    ctx.fillStyle = HEAT_COLOURS[heatBand(u.heat)];
    ctx.font = "700 9px system-ui, sans-serif";
    ctx.fillText(String(u.heat), hx, hy + 0.5);
  }

  // Armor and internal-structure bars under the token.
  if (s.radius >= R_STACKED && !isEjectedCrew(u)) {
    const w = r * 2;
    const x0 = p.x - r;
    let y0 = p.y + r + 3;
    for (const [cur, max] of [
      [u.armorRemaining, u.armorMax],
      [u.internalRemaining, u.internalMax],
    ] as const) {
      if (max <= 0) continue;
      const f = fraction(cur, max);
      ctx.fillStyle = "rgba(0,0,0,0.75)";
      ctx.fillRect(x0 - 1, y0 - 1, w + 2, 6);
      ctx.fillStyle = "#3a2323";
      ctx.fillRect(x0, y0, w, 4);
      ctx.fillStyle = healthColour(f);
      ctx.fillRect(x0, y0, w * f, 4);
      y0 += 6;
    }
    if (o.detailed) {
      ctx.font = "600 10px system-ui, sans-serif";
      ctx.textBaseline = "top";
      const label = u.model || u.chassis || u.name;
      const tw = ctx.measureText(label).width;
      ctx.fillStyle = "rgba(14,17,20,0.72)";
      ctx.fillRect(p.x - tw / 2 - 3, y0 + 1, tw + 6, 13);
      ctx.fillStyle = "#ffffff";
      ctx.fillText(label, p.x, y0 + 2);
    }
  }
}
