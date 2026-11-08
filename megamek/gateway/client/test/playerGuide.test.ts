// MegaMek web client - the README's Player guide mirrors the in-app help (UX U5). GPLv3, part of MegaMek.
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { CONTROLS, GROUPS, type ControlDef } from "../src/guide/controls";
import { parse, plain } from "../src/guide/markup";

const readme = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), "../../README.md"), "utf8");
const guide = readme.slice(readme.indexOf("## Player guide"), readme.indexOf("\n## ", readme.indexOf("## Player guide") + 5));
/** The guide as plain prose: no markdown emphasis or code ticks, single spaces. */
const prose = guide.replace(/\*\*|`/g, "").replace(/\s+/g, " ");

describe("Player guide (megamek/gateway/README.md)", () => {
  it("exists and has a section for every help section", () => {
    expect(guide.length).toBeGreaterThan(2000);
    for (const g of GROUPS) expect(guide, g.title).toContain(`### ${g.title}`);
  });

  it("names every key the client binds", () => {
    for (const c of CONTROLS as readonly ControlDef[]) {
      for (const key of c.keys ?? []) expect(guide, `${c.id}: ${key}`).toContain(`\`${key}\``);
    }
  });

  it("says what each phase is for in the same words as the in-app help", () => {
    for (const g of GROUPS.filter((g) => g.group !== "anytime" && g.purpose)) {
      const sentence = plain(parse(g.purpose!)).replace(/\s+/g, " ");
      expect(prose, g.group).toContain(sentence);
    }
  });

  it("carries the touch note", () => {
    expect(prose).toContain("isn't touch-optimised yet");
  });
});
