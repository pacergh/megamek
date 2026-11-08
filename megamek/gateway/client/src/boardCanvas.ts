// MegaMek spectator client - the board canvas: camera (fit, pan, zoom, pinch), hit-testing and the draw loop.
// GPLv3, part of MegaMek.
import { renderBoardLayer, boardSignature, hexPath, type BoardLayer } from "./boardLayer";
import { boardPixelSize, hexAt, hexTopLeft, type Point } from "./hex";
import type { BoardView, HexView } from "./protocol";

/** Something drawn above the board, in board pixels (the camera transform is already applied). */
export interface Layer {
  draw(ctx: CanvasRenderingContext2D, scale: number, now: number): void;
  /** True while the layer is animating and needs another frame. */
  animating?(now: number): boolean;
}

export interface BoardCanvasEvents {
  hover(hex: Point | null, screen: Point): void;
  click(hex: Point | null, board: Point): void;
}

const MIN_SCALE = 0.08;
const MAX_SCALE = 4;
const DRAG_THRESHOLD = 4;

export class BoardCanvas {
  private readonly ctx: CanvasRenderingContext2D;
  private board: BoardView | null = null;
  private hexIndex = new Map<number, HexView>();
  private layer: BoardLayer | null = null;
  private layers: Layer[] = [];
  private scale = 1;
  private tx = 0;
  private ty = 0;
  private userMoved = false;
  private cssWidth = 0;
  private cssHeight = 0;
  private dpr = 1;
  private frame = 0;
  private hover: Point | null = null;
  private highlight: Point | null = null;
  private readonly pointers = new Map<number, Point>();
  private dragStart: Point | null = null;
  private dragged = false;
  private pinchDistance = 0;

  constructor(
    private readonly canvas: HTMLCanvasElement,
    private readonly events: BoardCanvasEvents,
  ) {
    this.ctx = canvas.getContext("2d", { alpha: false })!;
    new ResizeObserver(() => this.resize()).observe(canvas.parentElement ?? canvas);
    this.resize();
    this.bindInput();
  }

  addLayer(layer: Layer): void {
    this.layers.push(layer);
    this.requestDraw();
  }

  /** Re-renders the cached board bitmap only when the map content actually changed. */
  setBoard(board: BoardView | undefined): void {
    if (!board || !board.width || !board.height) {
      this.board = null;
      this.layer = null;
      this.requestDraw();
      return;
    }
    const sameSize = this.board?.width === board.width && this.board?.height === board.height;
    this.board = board;
    this.hexIndex = new Map(board.hexes.map((hex) => [hex.y * board.width + hex.x, hex]));
    if (this.layer?.signature !== boardSignature(board)) {
      const t0 = performance.now();
      this.layer = renderBoardLayer(board, Math.max(2, this.dpr));
      console.debug(`board ${board.width}x${board.height} rendered in ${(performance.now() - t0).toFixed(1)} ms`);
      if (!sameSize) this.userMoved = false;
      if (!this.userMoved) this.fit();
    }
    this.requestDraw();
  }

  get boardView(): BoardView | null {
    return this.board;
  }

  hexData(x: number, y: number): HexView | undefined {
    return this.board ? this.hexIndex.get(y * this.board.width + x) : undefined;
  }

  setHighlight(hex: Point | null): void {
    this.highlight = hex;
    this.requestDraw();
  }

  /** Fits the whole board into the view and resumes auto-fitting on resize. */
  fit(): void {
    this.userMoved = false;
    if (!this.board) return;
    const size = boardPixelSize(this.board.width, this.board.height);
    const pad = 16;
    this.scale = clamp(
      Math.min((this.cssWidth - pad * 2) / size.width, (this.cssHeight - pad * 2) / size.height),
      MIN_SCALE,
      MAX_SCALE,
    );
    this.tx = (this.cssWidth - size.width * this.scale) / 2;
    this.ty = (this.cssHeight - size.height * this.scale) / 2;
    this.requestDraw();
  }

  zoomBy(factor: number, at: Point = { x: this.cssWidth / 2, y: this.cssHeight / 2 }): void {
    const next = clamp(this.scale * factor, MIN_SCALE, MAX_SCALE);
    const k = next / this.scale;
    this.tx = at.x - (at.x - this.tx) * k;
    this.ty = at.y - (at.y - this.ty) * k;
    this.scale = next;
    this.userMoved = true;
    this.requestDraw();
  }

  /** Pans so a board pixel is centred (used to jump to a selected unit), unless it is already comfortably visible. */
  reveal(p: Point): void {
    const sx = p.x * this.scale + this.tx;
    const sy = p.y * this.scale + this.ty;
    const margin = 60;
    if (sx > margin && sy > margin && sx < this.cssWidth - margin && sy < this.cssHeight - margin) return;
    this.tx = this.cssWidth / 2 - p.x * this.scale;
    this.ty = this.cssHeight / 2 - p.y * this.scale;
    this.userMoved = true;
    this.requestDraw();
  }

  requestDraw(): void {
    if (!this.frame) this.frame = requestAnimationFrame((now) => this.draw(now));
  }

  /** Board pixels -> canvas CSS pixels (inverse of toBoard). */
  toScreen(board: Point): Point {
    return { x: board.x * this.scale + this.tx, y: board.y * this.scale + this.ty };
  }

  toBoard(screen: Point): Point {
    return { x: (screen.x - this.tx) / this.scale, y: (screen.y - this.ty) / this.scale };
  }

  private hexUnder(screen: Point): Point | null {
    if (!this.board) return null;
    const b = this.toBoard(screen);
    return hexAt(b.x, b.y, this.board.width, this.board.height);
  }

  private resize(): void {
    const rect = this.canvas.getBoundingClientRect();
    this.dpr = window.devicePixelRatio || 1;
    this.cssWidth = Math.max(1, rect.width);
    this.cssHeight = Math.max(1, rect.height);
    this.canvas.width = Math.round(this.cssWidth * this.dpr);
    this.canvas.height = Math.round(this.cssHeight * this.dpr);
    if (!this.userMoved) this.fit();
    this.requestDraw();
  }

  private draw(now: number): void {
    this.frame = 0;
    const ctx = this.ctx;
    ctx.setTransform(this.dpr, 0, 0, this.dpr, 0, 0);
    ctx.fillStyle = getComputedStyle(this.canvas).getPropertyValue("--board-bg").trim() || "#101317";
    ctx.fillRect(0, 0, this.cssWidth, this.cssHeight);
    if (!this.layer || !this.board) return;

    ctx.translate(this.tx, this.ty);
    ctx.scale(this.scale, this.scale);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = "high";
    ctx.drawImage(this.layer.canvas, 0, 0, this.layer.width, this.layer.height);

    for (const [hex, colour, width] of [
      [this.hover, "rgba(255,255,255,0.7)", 2],
      [this.highlight, "#ffd75e", 3],
    ] as const) {
      if (!hex) continue;
      const tl = hexTopLeft(hex.x, hex.y);
      ctx.save();
      ctx.translate(tl.x, tl.y);
      hexPath(ctx);
      ctx.strokeStyle = colour;
      ctx.lineWidth = width / Math.min(1, this.scale);
      ctx.stroke();
      ctx.restore();
    }

    let animating = false;
    for (const layer of this.layers) {
      ctx.save();
      layer.draw(ctx, this.scale, now);
      ctx.restore();
      if (layer.animating?.(now)) animating = true;
    }
    if (animating) this.requestDraw();
  }

  private bindInput(): void {
    const c = this.canvas;
    const local = (e: { clientX: number; clientY: number }): Point => {
      const r = c.getBoundingClientRect();
      return { x: e.clientX - r.left, y: e.clientY - r.top };
    };

    c.addEventListener(
      "wheel",
      (e) => {
        e.preventDefault();
        // Trackpad pinch arrives as ctrl+wheel with small deltas; mouse wheels as large ones.
        const factor = Math.exp(-e.deltaY * (e.ctrlKey ? 0.01 : 0.0015));
        this.zoomBy(factor, local(e));
      },
      { passive: false },
    );

    c.addEventListener("pointerdown", (e) => {
      c.setPointerCapture(e.pointerId);
      this.pointers.set(e.pointerId, local(e));
      if (this.pointers.size === 1) {
        this.dragStart = local(e);
        this.dragged = false;
      } else if (this.pointers.size === 2) {
        const [a, b] = [...this.pointers.values()];
        this.pinchDistance = Math.hypot(a!.x - b!.x, a!.y - b!.y);
        this.dragged = true;
      }
    });

    c.addEventListener("pointermove", (e) => {
      const p = local(e);
      const prev = this.pointers.get(e.pointerId);
      if (!prev) {
        const hex = this.hexUnder(p);
        if (hex?.x !== this.hover?.x || hex?.y !== this.hover?.y) {
          this.hover = hex;
          this.requestDraw();
        }
        this.events.hover(hex, p);
        return;
      }
      this.pointers.set(e.pointerId, p);
      if (this.pointers.size === 2) {
        const [a, b] = [...this.pointers.values()];
        const dist = Math.hypot(a!.x - b!.x, a!.y - b!.y);
        if (this.pinchDistance > 0) this.zoomBy(dist / this.pinchDistance, { x: (a!.x + b!.x) / 2, y: (a!.y + b!.y) / 2 });
        this.pinchDistance = dist;
        return;
      }
      if (this.dragStart && !this.dragged && Math.hypot(p.x - this.dragStart.x, p.y - this.dragStart.y) > DRAG_THRESHOLD) {
        this.dragged = true;
        c.classList.add("panning");
      }
      if (this.dragged) {
        this.tx += p.x - prev.x;
        this.ty += p.y - prev.y;
        this.userMoved = true;
        this.requestDraw();
      }
    });

    const end = (e: PointerEvent) => {
      if (!this.pointers.has(e.pointerId)) return;
      this.pointers.delete(e.pointerId);
      if (this.pointers.size === 0) {
        c.classList.remove("panning");
        if (!this.dragged && e.type === "pointerup") {
          const p = local(e);
          this.events.click(this.hexUnder(p), this.toBoard(p));
        }
        this.dragStart = null;
        this.pinchDistance = 0;
      }
    };
    c.addEventListener("pointerup", end);
    c.addEventListener("pointercancel", end);
    c.addEventListener("pointerleave", () => {
      if (this.pointers.size) return;
      this.hover = null;
      this.events.hover(null, { x: 0, y: 0 });
      this.requestDraw();
    });
    c.addEventListener("dblclick", () => this.fit());
  }
}

function clamp(v: number, lo: number, hi: number): number {
  return Math.max(lo, Math.min(hi, v));
}
