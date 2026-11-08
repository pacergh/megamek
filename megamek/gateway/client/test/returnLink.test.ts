// MegaMek web client - the ?return= link back to the launcher (protocol 0.7 client). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { returnLabel, returnUrl } from "../src/returnLink";

const page = "http://192.168.1.35:3000/campaigns/c1/bouts/b1";

describe("returnUrl", () => {
  it("takes an http(s) page from ?return=", () => {
    expect(returnUrl(`?return=${encodeURIComponent(page)}`)).toBe(page);
    expect(returnUrl("?return=https%3A%2F%2Fsolaris.example.com%2F")).toBe("https://solaris.example.com/");
  });

  it("ignores anything that isn't an http(s) URL", () => {
    expect(returnUrl("")).toBeNull();
    expect(returnUrl("?seat=Red")).toBeNull();
    expect(returnUrl("?return=javascript%3Aalert(1)")).toBeNull();
    expect(returnUrl("?return=data%3Atext%2Fhtml%2Chi")).toBeNull();
    expect(returnUrl("?return=not%20a%20url")).toBeNull();
  });
});

describe("returnLabel", () => {
  it("names the launcher when it says who it is, else its host", () => {
    expect(returnLabel(`?returnName=the%20campaign%20manager`, page)).toBe("← Back to the campaign manager");
    expect(returnLabel("", page)).toBe("← Back to 192.168.1.35:3000");
    expect(returnLabel(`?returnName=${"x".repeat(80)}`, page)).toBe(`← Back to ${"x".repeat(60)}`);
  });
});
