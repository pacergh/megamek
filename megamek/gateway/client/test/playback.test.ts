// MegaMek spectator client - playback queue tests. GPLv3, part of MegaMek.
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { CATCH_UP_AT, DEFAULT_STEP_MS, MAX_QUEUE, Playback, stepFromQuery } from "../src/playback";

describe("Playback", () => {
  let now = 0;
  let shown: number[] = [];
  const make = (step: number) => new Playback<number>(step, { show: (f) => shown.push(f), changed: () => {} }, () => now);
  const advance = (ms: number) => {
    now += ms;
    vi.advanceTimersByTime(ms);
  };

  beforeEach(() => {
    vi.useFakeTimers();
    now = 1000;
    shown = [];
  });
  afterEach(() => vi.useRealTimers());

  it("shows a frame at once when idle, then paces a burst one per step", () => {
    const p = make(700);
    p.push(1);
    vi.advanceTimersByTime(0);
    expect(shown).toEqual([1]);
    p.push(2);
    p.push(3);
    p.push(4);
    advance(699);
    expect(shown).toEqual([1]);
    advance(1);
    expect(shown).toEqual([1, 2]);
    advance(700);
    advance(700);
    expect(shown).toEqual([1, 2, 3, 4]);
    expect(p.length).toBe(0);
  });

  it("live mode (step 0) shows every frame immediately", () => {
    const p = make(0);
    p.push(1);
    p.push(2);
    expect(shown).toEqual([1, 2]);
  });

  it("pauses, single-steps and resumes", () => {
    const p = make(100);
    p.setPaused(true);
    p.push(1);
    p.push(2);
    advance(1000);
    expect(shown).toEqual([]);
    p.next();
    expect(shown).toEqual([1]);
    p.setPaused(false);
    advance(100);
    expect(shown).toEqual([1, 2]);
  });

  it("flush jumps to the newest frame", () => {
    const p = make(500);
    p.push(1);
    vi.advanceTimersByTime(0);
    p.push(2);
    p.push(3);
    p.flush();
    expect(shown).toEqual([1, 3]);
    expect(p.length).toBe(0);
  });

  it("drops the oldest frames beyond the cap", () => {
    const p = make(1000);
    p.setPaused(true);
    for (let i = 0; i < MAX_QUEUE + 5; i++) p.push(i);
    expect(p.length).toBe(MAX_QUEUE);
    expect(p.droppedFrames).toBe(5);
    p.next();
    expect(shown).toEqual([5]);
  });

  it("catches up on a long backlog, never faster than a quarter step", () => {
    const p = make(800);
    p.setPaused(true);
    for (let i = 0; i < CATCH_UP_AT; i++) p.push(i);
    expect(p.effectiveStep).toBe(800);
    for (let i = 0; i < CATCH_UP_AT; i++) p.push(i);
    expect(p.effectiveStep).toBe(400);
    for (let i = 0; i < 200; i++) p.push(i);
    expect(p.effectiveStep).toBe(200);
    p.catchUp = false;
    expect(p.effectiveStep).toBe(800);
  });

  it("reads ?step like the spike page", () => {
    expect(stepFromQuery("")).toBe(DEFAULT_STEP_MS);
    expect(stepFromQuery("?step=0")).toBe(0);
    expect(stepFromQuery("?step=250")).toBe(250);
    expect(stepFromQuery("?step=abc")).toBe(DEFAULT_STEP_MS);
  });

  it("clear drops the backlog without showing it", () => {
    const p = make(500);
    p.setPaused(true);
    p.push(1);
    p.push(2);
    p.clear();
    expect(p.length).toBe(0);
    p.setPaused(false);
    p.push(3);
    advance(1);
    expect(shown).toEqual([3]);
  });
});
