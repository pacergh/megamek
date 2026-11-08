// MegaMek spectator client - unit icon loading and fallback. GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { IconCache, gatewayHttpBase } from "../src/unitArt";

describe("gatewayHttpBase", () => {
  it("turns the socket URL into the gateway's HTTP origin", () => {
    expect(gatewayHttpBase("ws://localhost:8080/ws")).toBe("http://localhost:8080");
    expect(gatewayHttpBase("wss://arena.example.test/ws")).toBe("https://arena.example.test");
    expect(gatewayHttpBase("ws://127.0.0.1:8346/ws")).toBe("http://127.0.0.1:8346");
  });
});

describe("IconCache", () => {
  function fakeLoader() {
    const calls: { url: string; done: () => void; failed: () => void }[] = [];
    const load = (url: string, done: () => void, failed: () => void) => {
      calls.push({ url, done, failed });
      return { url } as unknown as CanvasImageSource;
    };
    return { calls, load };
  }

  it("keeps the glyph until the icon has loaded, then redraws with it", () => {
    const { calls, load } = fakeLoader();
    let redraws = 0;
    const cache = new IconCache("http://gw:8080", () => redraws++, load);
    expect(cache.image("/art/units/meks/Shadowhawk.png")).toBeNull();
    expect(calls).toHaveLength(1);
    expect(calls[0]!.url).toBe("http://gw:8080/art/units/meks/Shadowhawk.png");
    calls[0]!.done();
    expect(redraws).toBe(1);
    expect(cache.image("/art/units/meks/Shadowhawk.png")).toEqual({ url: "http://gw:8080/art/units/meks/Shadowhawk.png" });
    expect(calls).toHaveLength(1);
  });

  it("falls back to the glyph for units without an icon or with a broken one", () => {
    const { calls, load } = fakeLoader();
    const cache = new IconCache("http://gw:8080", () => {}, load);
    expect(cache.image(null)).toBeNull();
    expect(calls).toHaveLength(0);
    expect(cache.image("/art/units/missing.png")).toBeNull();
    calls[0]!.failed();
    expect(cache.image("/art/units/missing.png")).toBeNull();
    expect(calls).toHaveLength(1);
    expect(cache.failed()).toEqual(["/art/units/missing.png"]);
  });
});
