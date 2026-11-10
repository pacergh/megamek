// MegaMek web client - seat helper tests (protocol 0.3). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import type { HelloFrame, PlayerView } from "../src/protocol";
import { resolveSocketUrl } from "../src/net";
import { concedeShown, initialSeatRequest, joinRequest, loadSeat, openSeats, storeSeat } from "../src/seatPanel";

const player = (id: number, name: string, ghost: boolean, observer = false): PlayerView => ({
  id,
  name,
  team: id,
  colour: "blue",
  bot: false,
  observer,
  ghost,
  done: false,
});

const hello = (seats: boolean): HelloFrame => ({
  type: "hello",
  protocol: "mm-spectator/0.3",
  server: "MegaMek test",
  connectionId: 1,
  role: "spectator",
  gameAttached: true,
  spectators: true,
  seats,
  seatKey: false,
  unitArt: false,
  seatTokens: false,
  watchToken: false,
});

class MemoryStorage {
  data = new Map<string, string>();
  getItem(k: string) {
    return this.data.get(k) ?? null;
  }
  setItem(k: string, v: string) {
    this.data.set(k, v);
  }
  removeItem(k: string) {
    this.data.delete(k);
  }
}

describe("seats", () => {
  it("offers only ghost players, observers last", () => {
    const open = openSeats([player(0, "Observer", true, true), player(1, "Red", false), player(2, "Blue", true)]);
    expect(open.map((p) => p.name)).toEqual(["Blue", "Observer"]);
  });

  it("resumes a stored seat before joining by ?seat=, and does nothing without seats", () => {
    const stored = { playerId: 2, playerName: "Blue", token: "abc" };
    expect(initialSeatRequest(hello(true), stored, "Red")).toEqual({ type: "resume", token: "abc" });
    expect(initialSeatRequest(hello(true), null, "Red")).toEqual({ type: "join", player: "Red" });
    expect(initialSeatRequest(hello(true), null, null)).toBeNull();
    expect(initialSeatRequest(hello(false), stored, "Red")).toBeNull();
  });

  it("0.10: a join link joins with its token; a stored seat still resumes first", () => {
    const stored = { playerId: 2, playerName: "Blue", token: "abc" };
    expect(initialSeatRequest(hello(true), null, "Kai (Brandt)", "a-101-xyz")).toEqual({ type: "join", player: "Kai (Brandt)", token: "a-101-xyz" });
    expect(initialSeatRequest(hello(true), stored, "Kai (Brandt)", "a-101-xyz")).toEqual({ type: "resume", token: "abc" });
    expect(joinRequest("Red", null)).toEqual({ type: "join", player: "Red" });
  });

  it("0.10: a watch link presents its token on the socket", () => {
    const loc = (search: string) => ({ search, protocol: "http:", host: "game.local:8346" });
    expect(resolveSocketUrl(loc(""), false)).toBe("ws://game.local:8346/ws");
    expect(resolveSocketUrl(loc("?watch=watch-abc_D"), false)).toBe("ws://game.local:8346/ws?watch=watch-abc_D");
    expect(resolveSocketUrl(loc("?watch=watch-1&ws=ws://other:9000/ws"), false)).toBe("ws://other:9000/ws?watch=watch-1");
    expect(resolveSocketUrl({ search: "?watch=w", protocol: "https:", host: "h" }, false)).toBe("wss://h/ws?watch=w");
  });

  it("stores and forgets the seat; tolerates broken or missing storage", () => {
    const storage = new MemoryStorage();
    const seat = { playerId: 1, playerName: "Red", token: "t" };
    storeSeat(storage, seat);
    expect(loadSeat(storage)).toEqual(seat);
    storeSeat(storage, null);
    expect(loadSeat(storage)).toBeNull();
    storage.setItem("mm.seat", "{not json");
    expect(loadSeat(storage)).toBeNull();
    expect(loadSeat(null)).toBeNull();
    const throwing = {
      getItem(): string | null {
        throw new Error("denied");
      },
    };
    expect(loadSeat(throwing)).toBeNull();
  });
});

describe("concede (0.7)", () => {
  it("is offered while a game is played, not in the lobby or once it is won", () => {
    expect(concedeShown("movement")).toBe(true);
    expect(concedeShown("initiative_report")).toBe(true);
    expect(concedeShown("lounge")).toBe(false);
    expect(concedeShown("victory")).toBe(false);
    expect(concedeShown(null)).toBe(false);
  });
});
