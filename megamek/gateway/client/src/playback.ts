// MegaMek spectator client - playback queue so fast bot games are watchable. GPLv3, part of MegaMek.
//
// Princess can play a whole phase in under 100 ms, and the gateway sends a snapshot for every phase and turn. Frames
// are therefore queued and shown at most one per `step` ms (the spike page's ?step=ms behaviour; ?step=0 = live).
// A frame that arrives while the queue is idle and the last frame is older than `step` is shown at once, so a slow
// human game has no added latency.

export const DEFAULT_STEP_MS = 700;
export const MAX_QUEUE = 300;
/**
 * Backlog length above which playback speeds up so a looping bot server can't leave the viewer minutes behind:
 * the effective step shrinks in proportion to the backlog, down to a quarter of the chosen step.
 */
export const CATCH_UP_AT = 40;

export interface PlaybackEvents<T> {
  show(frame: T): void;
  /** Queue length or pause state changed. */
  changed(): void;
}

export class Playback<T> {
  private readonly queue: T[] = [];
  private lastShown = -Infinity;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private pausedFlag = false;
  private dropped = 0;
  /** Shrink the step while the backlog is longer than CATCH_UP_AT (see there). */
  catchUp = true;

  constructor(
    private stepMs: number,
    private readonly events: PlaybackEvents<T>,
    private readonly clock: () => number = () => performance.now(),
  ) {}

  get step(): number {
    return this.stepMs;
  }

  /** The step actually in use right now (smaller than `step` while catching up). */
  get effectiveStep(): number {
    if (!this.catchUp || this.queue.length <= CATCH_UP_AT) return this.stepMs;
    return Math.max(this.stepMs / 4, (this.stepMs * CATCH_UP_AT) / this.queue.length);
  }

  get length(): number {
    return this.queue.length;
  }

  get paused(): boolean {
    return this.pausedFlag;
  }

  /** Frames discarded because the queue overflowed (the oldest go first). */
  get droppedFrames(): number {
    return this.dropped;
  }

  push(frame: T): void {
    if (this.stepMs <= 0 && !this.pausedFlag) {
      this.lastShown = this.clock();
      this.events.show(frame);
      return;
    }
    this.queue.push(frame);
    if (this.queue.length > MAX_QUEUE) {
      this.dropped += this.queue.length - MAX_QUEUE;
      this.queue.splice(0, this.queue.length - MAX_QUEUE);
    }
    this.schedule();
    this.events.changed();
  }

  setStep(ms: number): void {
    this.stepMs = Math.max(0, ms);
    if (this.stepMs === 0) this.flush();
    else this.schedule(true);
    this.events.changed();
  }

  setPaused(paused: boolean): void {
    this.pausedFlag = paused;
    if (!paused) this.schedule(true);
    else this.clearTimer();
    this.events.changed();
  }

  /** Drops the backlog without showing anything (the feed changed under it). */
  clear(): void {
    this.clearTimer();
    this.queue.length = 0;
    this.lastShown = -Infinity;
    this.events.changed();
  }

  /** Jumps to the newest frame, discarding the backlog. */
  flush(): void {
    this.clearTimer();
    const latest = this.queue.at(-1);
    this.queue.length = 0;
    if (latest !== undefined) {
      this.lastShown = this.clock();
      this.events.show(latest);
    }
    this.events.changed();
  }

  /** Shows the next queued frame now (single-step while paused). */
  next(): void {
    const frame = this.queue.shift();
    if (frame === undefined) return;
    this.lastShown = this.clock();
    this.events.show(frame);
    this.events.changed();
    if (!this.pausedFlag) this.schedule(true);
  }

  private clearTimer(): void {
    if (this.timer !== undefined) clearTimeout(this.timer);
    this.timer = undefined;
  }

  private schedule(reset = false): void {
    if (this.pausedFlag || this.queue.length === 0) return;
    if (this.timer !== undefined) {
      if (!reset) return;
      this.clearTimer();
    }
    const wait = Math.max(0, this.lastShown + this.effectiveStep - this.clock());
    this.timer = setTimeout(() => {
      this.timer = undefined;
      this.next();
    }, wait);
  }
}

/** Reads ?step=ms (default 700, 0 = live) the way the spike's spectator-test.html did. */
export function stepFromQuery(search: string): number {
  const raw = new URLSearchParams(search).get("step");
  if (raw === null || raw.trim() === "") return DEFAULT_STEP_MS;
  const n = Number(raw);
  return Number.isFinite(n) && n >= 0 ? n : DEFAULT_STEP_MS;
}
