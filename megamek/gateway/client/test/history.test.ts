// MegaMek web client - replay buffer tests. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { ReplayBuffer } from "../src/history";
import type { StateFrame } from "../src/protocol";

const frame = (gameId: string, seq: number, round = 1, phase = "movement"): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq,
  gameId,
  phase,
  round,
  boardRevision: 1,
  boards: [],
  players: [],
  units: [],
  attacks: [],
  log: [],
});

describe("ReplayBuffer", () => {
  it("keeps the frames of the current game in order, without duplicates", () => {
    const h = new ReplayBuffer();
    h.push(frame("g", 1));
    h.push(frame("g", 2));
    h.push(frame("g", 2));
    expect(h.length).toBe(2);
    expect(h.at(0)!.seq).toBe(1);
    expect(h.at(99)!.seq).toBe(2);
    expect(h.at(-5)!.seq).toBe(1);
  });

  it("a new game starts over; the cap drops the oldest", () => {
    const h = new ReplayBuffer(3);
    for (let s = 1; s <= 5; s++) h.push(frame("g", s));
    expect([0, 1, 2].map((i) => h.at(i)!.seq)).toEqual([3, 4, 5]);
    expect(h.dropped).toBe(2);
    h.push(frame("next", 9));
    expect(h.length).toBe(1);
    expect(h.dropped).toBe(0);
  });

  it("finds where a viewer is and labels frames", () => {
    const h = new ReplayBuffer();
    for (const s of [3, 5, 8]) h.push(frame("g", s));
    expect(h.indexOfSeq(6)).toBe(1);
    expect(h.indexOfSeq(100)).toBe(2);
    expect(h.indexOfSeq(1)).toBe(0);
    expect(ReplayBuffer.label(frame("g", 1, 4, "firing_report"))).toBe("R4 · firing report");
  });
});
