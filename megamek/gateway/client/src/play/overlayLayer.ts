// MegaMek web client - order overlays on the board: movement envelope, deployment hexes, planned path, target.
// GPLv3, part of MegaMek.
//
// Everything drawn here comes from the gateway's replies, i.e. from the engine: which hexes are reachable and how
// (walk / run / jump), the compiled steps of a planned path and which of them are legal. The layer only draws.
import type { Layer } from "../boardCanvas";
import { hexPath } from "../boardLayer";
import { facingVector, hexCenter, hexTopLeft, type Point } from "../hex";
import { drawMineBadge } from "../mineLayer";
import type { LaidMine, MovePlanFrame, Position, ReachableHex } from "../protocol";

/** Fill per engine movement type of the cheapest path to a hex, as the Java client colours its envelope. */
export const ENVELOPE_COLOURS: Readonly<Record<string, string>> = {
  walk: "rgba(80, 200, 120, 0.30)",
  run: "rgba(240, 200, 60, 0.30)",
  sprint: "rgba(240, 130, 60, 0.30)",
  jump: "rgba(90, 160, 255, 0.30)",
  backwards: "rgba(80, 200, 120, 0.30)",
};

export function envelopeColour(moveType: string): string {
  return ENVELOPE_COLOURS[moveType] ?? "rgba(200, 200, 200, 0.25)";
}

export class OverlayLayer implements Layer {
  private envelope: ReachableHex[] = [];
  private deployHexes: Position[] = [];
  private plan: MovePlanFrame | null = null;
  private target: Position | null = null;
  /** Targets whose weapons are held until the unit fires (0.9): a dashed ring. */
  private held: Position[] = [];
  /** Minefields placed in the minefield deployment phase and not yet laid (0.9): dashed badges. */
  private plannedMines: LaidMine[] = [];
  private pick: Position | null = null;
  /** The forward arc of the firing unit's torso (0.8 attack plans), as the engine computed it. */
  private arc: Position[] = [];
  boardId = 0;

  constructor(private readonly onChange: () => void) {}

  setEnvelope(hexes: readonly ReachableHex[]): void {
    this.envelope = [...hexes];
    this.onChange();
  }

  setDeployHexes(hexes: readonly Position[]): void {
    this.deployHexes = [...hexes];
    this.onChange();
  }

  setPlan(plan: MovePlanFrame | null): void {
    this.plan = plan;
    this.onChange();
  }

  /** The unit being attacked (a red ring). */
  setTarget(at: Position | null): void {
    this.target = at;
    this.onChange();
  }

  /** Targets the firing unit has weapons held at (0.9 split fire). */
  setHeld(at: readonly Position[]): void {
    this.held = [...at];
    this.onChange();
  }

  /** Minefields placed but not yet laid (0.9 minefield deployment). */
  setPlannedMines(mines: readonly LaidMine[]): void {
    this.plannedMines = [...mines];
    this.onChange();
  }

  /** A chosen hex (deployment hex, destination) without a plan yet. */
  setPick(at: Position | null): void {
    this.pick = at;
    this.onChange();
  }

  /** Hexes in the firing unit's forward arc; drawn faintly under everything else. */
  setArc(hexes: readonly Position[]): void {
    this.arc = [...hexes];
    this.onChange();
  }

  clear(): void {
    this.arc = [];
    this.envelope = [];
    this.deployHexes = [];
    this.plan = null;
    this.target = null;
    this.held = [];
    this.plannedMines = [];
    this.pick = null;
    this.onChange();
  }

  envelopeAt(x: number, y: number): ReachableHex | undefined {
    return this.envelope.find((h) => h.x === x && h.y === y);
  }

  isDeployHex(x: number, y: number): boolean {
    return this.deployHexes.some((h) => h.x === x && h.y === y);
  }

  draw(ctx: CanvasRenderingContext2D, scale: number): void {
    const px = 1 / Math.max(0.35, scale);
    for (const h of this.arc) fillHex(ctx, h.x, h.y, "rgba(255, 170, 60, 0.13)");
    for (const h of this.envelope) fillHex(ctx, h.x, h.y, envelopeColour(h.moveType));
    // Deployment hexes are what a new player is told to click: tinted and outlined so they stand out on any terrain.
    for (const h of this.deployHexes) fillHex(ctx, h.x, h.y, "rgba(120, 190, 255, 0.38)");
    for (const h of this.deployHexes) strokeHex(ctx, h.x, h.y, "rgba(159, 208, 255, 0.9)", 1.5 * px);
    if (scale >= 0.45) {
      ctx.font = "600 11px system-ui, sans-serif";
      ctx.textAlign = "center";
      ctx.textBaseline = "middle";
      for (const h of this.envelope) {
        const c = hexCenter(h.x, h.y);
        ctx.fillStyle = "rgba(0,0,0,0.55)";
        ctx.fillText(String(h.mp), c.x, c.y + 24);
      }
    }
    if (this.pick) strokeHex(ctx, this.pick.x, this.pick.y, "#9fd0ff", 3 * px);
    if (this.plan) drawPlan(ctx, this.plan, px);
    if (this.held.length) {
      ctx.save();
      ctx.setLineDash([10 * px, 6 * px]);
      for (const h of this.held) strokeHex(ctx, h.x, h.y, "#ff9a3c", 3 * px);
      ctx.restore();
    }
    if (this.target) strokeHex(ctx, this.target.x, this.target.y, "#ff5a4a", 4 * px);
    if (this.plannedMines.length) {
      const slots = new Map<string, number>();
      for (const m of this.plannedMines) {
        const key = `${m.at.x},${m.at.y}`;
        const slot = slots.get(key) ?? 0;
        slots.set(key, slot + 1);
        strokeHex(ctx, m.at.x, m.at.y, "#ffd166", 2 * px);
        drawMineBadge(ctx, m.at, slot, m.type, m.density ?? 0, "#ffd166", scale, true, 1);
      }
    }
  }
}

function fillHex(ctx: CanvasRenderingContext2D, x: number, y: number, colour: string): void {
  const tl = hexTopLeft(x, y);
  ctx.save();
  ctx.translate(tl.x, tl.y);
  hexPath(ctx);
  ctx.fillStyle = colour;
  ctx.fill();
  ctx.restore();
}

function strokeHex(ctx: CanvasRenderingContext2D, x: number, y: number, colour: string, width: number): void {
  const tl = hexTopLeft(x, y);
  ctx.save();
  ctx.translate(tl.x, tl.y);
  hexPath(ctx);
  ctx.strokeStyle = colour;
  ctx.lineWidth = width;
  ctx.stroke();
  ctx.restore();
}

/** Hex centres the path visits, in order, without repeats (turns in place add no point). */
export function pathPoints(plan: MovePlanFrame): { at: Point; legal: boolean; mp: number }[] {
  const points: { at: Point; legal: boolean; mp: number; key: string }[] = [];
  for (const step of plan.steps) {
    const key = `${step.x},${step.y}`;
    const last = points.at(-1);
    if (last && last.key === key) {
      last.legal = last.legal && step.legal;
      last.mp = step.mpUsed;
      continue;
    }
    points.push({ at: hexCenter(step.x, step.y), legal: step.legal, mp: step.mpUsed, key });
  }
  return points;
}

function drawPlan(ctx: CanvasRenderingContext2D, plan: MovePlanFrame, px: number): void {
  const points = pathPoints(plan);
  ctx.save();
  ctx.lineCap = "round";
  ctx.lineJoin = "round";
  for (let i = 1; i < points.length; i++) {
    const a = points[i - 1]!;
    const b = points[i]!;
    ctx.beginPath();
    ctx.moveTo(a.at.x, a.at.y);
    ctx.lineTo(b.at.x, b.at.y);
    ctx.strokeStyle = "rgba(0,0,0,0.6)";
    ctx.lineWidth = 7 * px;
    ctx.stroke();
    ctx.strokeStyle = b.legal ? (plan.moveType === "jump" ? "#7fb6ff" : "#ffffff") : "#ff5a4a";
    ctx.lineWidth = 3.5 * px;
    ctx.setLineDash(b.legal ? [] : [6 * px, 5 * px]);
    ctx.stroke();
    ctx.setLineDash([]);
  }
  for (const p of points.slice(1)) {
    ctx.beginPath();
    ctx.arc(p.at.x, p.at.y, 5 * px, 0, Math.PI * 2);
    ctx.fillStyle = p.legal ? "#ffffff" : "#ff5a4a";
    ctx.fill();
  }
  // Final facing: an arrow from the end hex's centre.
  if (plan.end) {
    const c = hexCenter(plan.end.x, plan.end.y);
    const v = facingVector(plan.facing);
    const tip = { x: c.x + v.x * 34, y: c.y + v.y * 34 };
    ctx.beginPath();
    ctx.moveTo(c.x, c.y);
    ctx.lineTo(tip.x, tip.y);
    ctx.strokeStyle = plan.legal ? "#ffd75e" : "#ff5a4a";
    ctx.lineWidth = 4 * px;
    ctx.stroke();
    const n = { x: -v.y, y: v.x };
    ctx.beginPath();
    ctx.moveTo(tip.x + v.x * 8, tip.y + v.y * 8);
    ctx.lineTo(tip.x + n.x * 8, tip.y + n.y * 8);
    ctx.lineTo(tip.x - n.x * 8, tip.y - n.y * 8);
    ctx.closePath();
    ctx.fillStyle = ctx.strokeStyle;
    ctx.fill();
    // MP used, beside the end hex.
    ctx.font = `700 ${Math.round(13 * Math.min(px, 1.6))}px system-ui, sans-serif`;
    ctx.textAlign = "left";
    ctx.textBaseline = "middle";
    const label = `${plan.mpUsed} MP${plan.legal ? "" : " ✗"}`;
    ctx.lineWidth = 3;
    ctx.strokeStyle = "rgba(0,0,0,0.85)";
    ctx.strokeText(label, c.x + 26, c.y - 26);
    ctx.fillStyle = plan.legal ? "#ffd75e" : "#ff8a7a";
    ctx.fillText(label, c.x + 26, c.y - 26);
  }
  ctx.restore();
}
