// MegaMek spectator client - fire lines and hit flashes from the structured attacks of protocol 0.2.
// GPLv3, part of MegaMek.
//
// The gateway reads every resolved attack of the current round out of the engine's reports (attacker, target, weapon,
// to-hit, roll, hit, damage, locations). This layer draws one line per attacker/target pair for the whole round and
// animates attacks the viewer has not seen yet: a tracer from attacker to target, then a flash with the damage (hit)
// or a puff beside the target (miss). Nothing here decides an outcome; it only draws what the engine reported.
import type { Layer } from "./boardCanvas";
import { hexCenter, type Point } from "./hex";
import type { AttackView, UnitView } from "./protocol";

const TOKEN_R = 22;
const TRACER_MS = 320;
const IMPACT_MS = 700;
const STAGGER_MS = 140;
const MAX_STAGGER_MS = 2200;
/** More new attacks than this at once (e.g. joining mid-round) are shown without animation. */
const MAX_ANIMATED = 40;

export interface AttackPair {
  attackerId: number;
  targetId: number;
  attacks: AttackView[];
  hits: number;
  misses: number;
  damage: number;
  physical: boolean;
}

/** Groups a round's attacks into one entry per attacker -> unit target (hex targets are left out). */
export function pairAttacks(attacks: readonly AttackView[]): AttackPair[] {
  const pairs = new Map<string, AttackPair>();
  for (const a of attacks) {
    if (a.targetId === null) continue;
    const key = `${a.attackerId}>${a.targetId}`;
    let p = pairs.get(key);
    if (!p) {
      p = { attackerId: a.attackerId, targetId: a.targetId, attacks: [], hits: 0, misses: 0, damage: 0, physical: false };
      pairs.set(key, p);
    }
    p.attacks.push(a);
    if (a.hit === true) p.hits++;
    else if (a.hit === false) p.misses++;
    p.damage += a.damage;
    if (a.kind === "physical") p.physical = true;
  }
  return [...pairs.values()];
}

/** Stable identity of an attack within a game. */
export function attackKey(gameId: string, a: AttackView): string {
  return `${gameId}:${a.round}:${a.index}`;
}

/**
 * Which attacks are new since the last frame, and when each one's animation starts. Too many at once (joining a game
 * mid-round, a resync) are treated as already seen.
 */
export function scheduleNew(
  gameId: string,
  attacks: readonly AttackView[],
  seen: Set<string>,
  now: number,
): Map<string, number> {
  const fresh = attacks.filter((a) => !seen.has(attackKey(gameId, a)));
  for (const a of fresh) seen.add(attackKey(gameId, a));
  const starts = new Map<string, number>();
  if (fresh.length > MAX_ANIMATED) return starts;
  fresh.forEach((a, i) => starts.set(attackKey(gameId, a), now + Math.min(i * STAGGER_MS, MAX_STAGGER_MS)));
  return starts;
}

export class AttackLayer implements Layer {
  private gameId = "";
  private attacks: AttackView[] = [];
  private pairs: AttackPair[] = [];
  private readonly seen = new Set<string>();
  private starts = new Map<string, number>();
  private readonly lastPos = new Map<number, { boardId: number; at: Point }>();
  private boardId = 0;
  private primed = false;
  visible = true;

  constructor(private readonly onChange: () => void) {}

  update(gameId: string, attacks: readonly AttackView[], units: readonly UnitView[], boardId: number, now: number): void {
    if (gameId !== this.gameId) {
      this.gameId = gameId;
      this.seen.clear();
      this.lastPos.clear();
      this.starts.clear();
      this.primed = false;
    }
    this.boardId = boardId;
    for (const u of units) {
      if (u.pos && !u.removed) this.lastPos.set(u.id, { boardId: u.boardId, at: hexCenter(u.pos.x, u.pos.y) });
    }
    this.attacks = [...attacks];
    this.pairs = pairAttacks(attacks);
    const fresh = scheduleNew(gameId, attacks, this.seen, now);
    // The very first frame after connecting shows the round's attacks statically.
    if (this.primed) for (const [k, t] of fresh) this.starts.set(k, t);
    this.primed = true;
    for (const [k, t] of this.starts) if (now - t > TRACER_MS + IMPACT_MS) this.starts.delete(k);
    this.onChange();
  }

  /** Attacks involving a unit (as attacker or target), for the detail panel. */
  involving(unitId: number): AttackView[] {
    return this.attacks.filter((a) => a.attackerId === unitId || a.targetId === unitId);
  }

  animating(now: number): boolean {
    if (!this.visible) return false;
    for (const t of this.starts.values()) if (now - t < TRACER_MS + IMPACT_MS) return true;
    return false;
  }

  private position(id: number): Point | null {
    const p = this.lastPos.get(id);
    return p && p.boardId === this.boardId ? p.at : null;
  }

  draw(ctx: CanvasRenderingContext2D, scale: number, now: number): void {
    if (!this.visible || !this.attacks.length) return;
    const px = 1 / Math.max(0.35, scale);
    ctx.lineCap = "round";
    for (const pair of this.pairs) {
      const a = this.position(pair.attackerId);
      const b = this.position(pair.targetId);
      if (!a || !b || (a.x === b.x && a.y === b.y)) continue;
      const animatingPair = pair.attacks.some((x) => {
        const t = this.starts.get(attackKey(this.gameId, x));
        return t !== undefined && now < t + TRACER_MS;
      });
      drawPairLine(ctx, a, b, pair, px, scale >= 0.5, animatingPair ? 0.35 : 1);
    }
    for (const attack of this.attacks) {
      const start = this.starts.get(attackKey(this.gameId, attack));
      if (start === undefined || attack.targetId === null) continue;
      const a = this.position(attack.attackerId);
      const b = this.position(attack.targetId);
      if (!a || !b) continue;
      drawAnimation(ctx, a, b, attack, now - start, px);
    }
  }
}

function shorten(a: Point, b: Point, by: number): [Point, Point] {
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const len = Math.hypot(dx, dy);
  const k = Math.min(by, len / 3) / len;
  return [
    { x: a.x + dx * k, y: a.y + dy * k },
    { x: b.x - dx * k, y: b.y - dy * k },
  ];
}

/** Shifts a line sideways (to its right), so fire in both directions between two units shows as two lines. */
function offsetLine(a: Point, b: Point, by: number): [Point, Point] {
  const dx = b.x - a.x;
  const dy = b.y - a.y;
  const len = Math.hypot(dx, dy) || 1;
  const ox = (-dy / len) * by;
  const oy = (dx / len) * by;
  return [
    { x: a.x + ox, y: a.y + oy },
    { x: b.x + ox, y: b.y + oy },
  ];
}

function drawPairLine(
  ctx: CanvasRenderingContext2D,
  from: Point,
  to: Point,
  pair: AttackPair,
  px: number,
  labels: boolean,
  alpha: number,
): void {
  const [a, b] = offsetLine(...shorten(from, to, TOKEN_R + 4), 5);
  const hit = pair.hits > 0;
  ctx.save();
  ctx.globalAlpha = alpha;
  ctx.strokeStyle = "rgba(0,0,0,0.55)";
  ctx.lineWidth = (hit ? 5 : 3.5) * px;
  ctx.setLineDash(hit ? [] : [7 * px, 6 * px]);
  ctx.beginPath();
  ctx.moveTo(a.x, a.y);
  ctx.lineTo(b.x, b.y);
  ctx.stroke();
  ctx.strokeStyle = hit ? (pair.physical ? "#f6c344" : "#ff6a3d") : "rgba(225,228,232,0.85)";
  ctx.lineWidth = (hit ? 2.5 : 1.6) * px;
  ctx.stroke();
  ctx.setLineDash([]);

  // Arrow head at the target end.
  const ang = Math.atan2(b.y - a.y, b.x - a.x);
  const head = 9 * px;
  ctx.beginPath();
  ctx.moveTo(b.x, b.y);
  ctx.lineTo(b.x - Math.cos(ang - 0.45) * head, b.y - Math.sin(ang - 0.45) * head);
  ctx.lineTo(b.x - Math.cos(ang + 0.45) * head, b.y - Math.sin(ang + 0.45) * head);
  ctx.closePath();
  ctx.fillStyle = ctx.strokeStyle;
  ctx.fill();

  // Between adjacent units the line is too short for a label (it would sit on the tokens); the detail panel has it.
  if (labels && Math.hypot(b.x - a.x, b.y - a.y) > 60) {
    // Label nearer the attacker, so the labels of fire in both directions don't sit on top of each other.
    const mx = a.x + (b.x - a.x) * 0.35;
    const my = a.y + (b.y - a.y) * 0.35;
    const text = `${pair.hits}/${pair.attacks.length}${pair.damage ? ` · ${pair.damage} dmg` : ""}`;
    ctx.font = `600 ${Math.round(10 * Math.min(px, 1.6))}px system-ui, sans-serif`;
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    const w = ctx.measureText(text).width + 8;
    ctx.fillStyle = "rgba(14,17,20,0.8)";
    ctx.fillRect(mx - w / 2, my - 7 * Math.min(px, 1.6), w, 14 * Math.min(px, 1.6));
    ctx.fillStyle = hit ? "#ffb199" : "#d7dce2";
    ctx.fillText(text, mx, my + 0.5);
  }
  ctx.restore();
}

function drawAnimation(ctx: CanvasRenderingContext2D, from: Point, to: Point, attack: AttackView, t: number, px: number): void {
  if (t < 0) return;
  const [a, b] = offsetLine(...shorten(from, to, TOKEN_R), 5);
  ctx.save();
  if (t < TRACER_MS) {
    const k = t / TRACER_MS;
    const x = a.x + (b.x - a.x) * k;
    const y = a.y + (b.y - a.y) * k;
    const tail = Math.max(0, k - 0.18);
    ctx.strokeStyle = attack.kind === "physical" ? "#ffe08a" : "#fff1c2";
    ctx.lineWidth = 3 * px;
    ctx.beginPath();
    ctx.moveTo(a.x + (b.x - a.x) * tail, a.y + (b.y - a.y) * tail);
    ctx.lineTo(x, y);
    ctx.stroke();
    ctx.beginPath();
    ctx.arc(x, y, 4 * px, 0, Math.PI * 2);
    ctx.fillStyle = "#ffffff";
    ctx.fill();
  } else if (t < TRACER_MS + IMPACT_MS) {
    const k = (t - TRACER_MS) / IMPACT_MS;
    const fade = 1 - k;
    if (attack.hit) {
      ctx.globalAlpha = fade;
      ctx.beginPath();
      ctx.arc(to.x, to.y, TOKEN_R * (0.6 + k * 1.1), 0, Math.PI * 2);
      ctx.fillStyle = "rgba(255, 140, 50, 0.35)";
      ctx.fill();
      ctx.lineWidth = 3 * px;
      ctx.strokeStyle = "#ffcf6a";
      ctx.stroke();
      if (attack.damage > 0) {
        ctx.font = `800 ${Math.round(15 * Math.min(px, 1.8))}px system-ui, sans-serif`;
        ctx.textAlign = "center";
        ctx.textBaseline = "middle";
        const y = to.y - TOKEN_R - 6 - k * 18;
        ctx.lineWidth = 3;
        ctx.strokeStyle = "rgba(0,0,0,0.8)";
        ctx.strokeText(`-${attack.damage}`, to.x, y);
        ctx.fillStyle = "#ffdf8a";
        ctx.fillText(`-${attack.damage}`, to.x, y);
      }
    } else {
      // A miss: a small puff beside the target, off the line of fire.
      const ang = Math.atan2(b.y - a.y, b.x - a.x) + ((attack.index % 2) * 2 - 1) * 0.9;
      const mx = to.x - Math.cos(ang) * (TOKEN_R + 10);
      const my = to.y - Math.sin(ang) * (TOKEN_R + 10);
      ctx.globalAlpha = fade * 0.8;
      ctx.beginPath();
      ctx.arc(mx, my, 5 + k * 9, 0, Math.PI * 2);
      ctx.fillStyle = "rgba(200, 200, 200, 0.5)";
      ctx.fill();
    }
  }
  ctx.restore();
}
