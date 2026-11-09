// MegaMek web client - minefields on the board (protocol 0.9): the ones this view knows of, as the engine filtered
// them (a seat sees its own, its team's and revealed enemy minefields; the spectator feed all), drawn as small badges
// in the owner's colour — the type's letter and the density. GPLv3, part of MegaMek.
import type { Layer } from "./boardCanvas";
import { isLightColour, playerColour } from "./colours";
import { hexCenter } from "./hex";
import type { MinefieldView, PlayerView, Position } from "./protocol";

/** The engine's minefield types (ViewModelBuilder.MINE_TYPES): a letter for the badge and a name for people. */
export const MINE_TYPES: Readonly<Record<string, { letter: string; name: string }>> = {
  conventional: { letter: "C", name: "Conventional" },
  "command-detonated": { letter: "D", name: "Command-detonated" },
  vibrabomb: { letter: "V", name: "Vibrabomb" },
  active: { letter: "A", name: "Active" },
  emp: { letter: "E", name: "EMP" },
  inferno: { letter: "I", name: "Inferno" },
  tripwire: { letter: "T", name: "Tripwire" },
  pitfall: { letter: "P", name: "Pitfall" },
};

export function mineName(type: string): string {
  return MINE_TYPES[type]?.name ?? type;
}

/** "Minefields: Conventional 20 (Red Team), Vibrabomb 15, ≥60 t (Blue Team)" for the hex info line, or "". */
export function describeMines(mines: readonly MinefieldView[], players: readonly PlayerView[]): string {
  if (!mines.length) return "";
  const parts = mines.map((m) => {
    const owner = players.find((p) => p.id === m.ownerId)?.name;
    return `${mineName(m.type)} ${m.density}${m.setting !== null ? `, ≥${m.setting} t` : ""}${owner ? ` (${owner})` : ""}`;
  });
  return `Minefield${mines.length > 1 ? "s" : ""}: ${parts.join(", ")}`;
}

/** Badge radius in board pixels: 9 at full size, larger when zoomed out so it stays readable (hexes are 84×72). */
export function badgeRadius(scale: number): number {
  return Math.min(15, Math.max(9, 5 / Math.max(scale, 0.05)));
}

/**
 * One badge: a disc with the type's letter (and, close up, the density beside it), in a row of badges (`slot`) in the
 * lower left of the hex — or, for `row` 1, the upper left. `planned` draws it dashed (placed, not laid yet).
 */
export function drawMineBadge(
  ctx: CanvasRenderingContext2D,
  at: Position,
  slot: number,
  type: string,
  density: number,
  colour: string,
  scale: number,
  planned = false,
  row = 0,
): void {
  const R = badgeRadius(scale);
  const c = hexCenter(at.x, at.y);
  const x = c.x - 26 + R + slot * (2 * R + 2);
  const y = row === 0 ? c.y + 34 - R : c.y - 34 + R;
  ctx.save();
  ctx.beginPath();
  ctx.arc(x, y, R, 0, Math.PI * 2);
  if (planned) {
    ctx.setLineDash([3, 2]);
    ctx.fillStyle = "rgba(0, 0, 0, 0.45)";
    ctx.fill();
    ctx.strokeStyle = colour;
    ctx.lineWidth = 2;
    ctx.stroke();
  } else {
    ctx.fillStyle = colour;
    ctx.fill();
    ctx.strokeStyle = "rgba(0, 0, 0, 0.75)";
    ctx.lineWidth = 1.5;
    ctx.stroke();
  }
  ctx.setLineDash([]);
  ctx.font = `700 ${Math.round(R * 1.25)}px system-ui, sans-serif`;
  ctx.textAlign = "center";
  ctx.textBaseline = "middle";
  ctx.fillStyle = planned ? colour : isLightColour(colour) ? "#111" : "#fff";
  ctx.fillText(MINE_TYPES[type]?.letter ?? "?", x, y + 0.5);
  if (scale >= 0.6) {
    ctx.font = "600 9px system-ui, sans-serif";
    ctx.textAlign = "left";
    ctx.fillStyle = "rgba(0, 0, 0, 0.75)";
    ctx.fillText(String(density), x + R + 1, y - R + 4);
  }
  ctx.restore();
}

export class MineLayer implements Layer {
  private mines: MinefieldView[] = [];
  private players: PlayerView[] = [];

  constructor(private readonly onChange: () => void) {}

  /** A state frame's minefields; an older frame (no `minefields`) shows none. */
  update(mines: readonly MinefieldView[] | undefined, players: readonly PlayerView[]): void {
    this.mines = [...(mines ?? [])];
    this.players = [...players];
    this.onChange();
  }

  at(x: number, y: number): MinefieldView[] {
    return this.mines.filter((m) => m.pos.x === x && m.pos.y === y);
  }

  get count(): number {
    return this.mines.length;
  }

  draw(ctx: CanvasRenderingContext2D, scale: number): void {
    if (!this.mines.length) return;
    const slots = new Map<string, number>();
    for (const m of this.mines) {
      const key = `${m.pos.x},${m.pos.y}`;
      const slot = slots.get(key) ?? 0;
      slots.set(key, slot + 1);
      drawMineBadge(ctx, m.pos, slot, m.type, m.density, playerColour(this.players, m.ownerId), scale);
    }
  }
}
