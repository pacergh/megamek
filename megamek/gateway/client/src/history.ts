// MegaMek web client - replay buffer: the state frames of the current game, for the scrubber. GPLv3, part of MegaMek.
//
// Every received state frame of the current game is kept (up to a cap, oldest dropped), so a viewer can scrub back
// through the game while live frames keep arriving. A new game id starts a new buffer.
import type { StateFrame } from "./protocol";

export const MAX_HISTORY = 600;

export class ReplayBuffer {
  private frames: StateFrame[] = [];
  private gameId = "";
  private droppedCount = 0;

  constructor(private readonly cap = MAX_HISTORY) {}

  /** Adds a frame; a frame of another game starts the buffer over. */
  push(frame: StateFrame): void {
    if (frame.gameId !== this.gameId) {
      this.frames = [];
      this.gameId = frame.gameId;
      this.droppedCount = 0;
    }
    const last = this.frames.at(-1);
    if (last && last.seq === frame.seq) return;
    this.frames.push(frame);
    if (this.frames.length > this.cap) {
      this.droppedCount += this.frames.length - this.cap;
      this.frames.splice(0, this.frames.length - this.cap);
    }
  }

  get length(): number {
    return this.frames.length;
  }

  /** Frames dropped from the start because of the cap. */
  get dropped(): number {
    return this.droppedCount;
  }

  at(index: number): StateFrame | undefined {
    return this.frames[Math.max(0, Math.min(this.frames.length - 1, index))];
  }

  /** The index of the newest frame at or before `seq` (where a viewer currently is), or the last index. */
  indexOfSeq(seq: number): number {
    for (let i = this.frames.length - 1; i >= 0; i--) if (this.frames[i]!.seq <= seq) return i;
    return 0;
  }

  /** A short label for a frame: "R3 · firing report". */
  static label(frame: StateFrame): string {
    return `R${frame.round} · ${frame.phase.replace(/_/g, " ")}`;
  }

  clear(): void {
    this.frames = [];
    this.gameId = "";
    this.droppedCount = 0;
  }
}
