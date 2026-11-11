// MegaMek spectator client - wire-contract guard. GPLv3, part of MegaMek.
//
// Reads the Java sources that define the spectator protocol and fails when src/protocol.ts no longer matches them:
//   - ViewModel.java          record components (names, order, basic type) for every record
//   - ViewModelBuilderTest    the Java wire-contract test's asserted field sets (jsonMatchesTheDocumentedSchema),
//                             for both the state and the board frame
//   - Frames.java             hello / error / pong field sets and the protocol id
//   - ViewModelBuilder.java   SCHEMA_VERSION
//   - docs/sample-state-frame.json and docs/sample-board-frame.json validate against the descriptors
import { readFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import {
  COMMAND_RECORDS,
  FRAMES,
  PROTOCOL,
  RECORDS,
  SCHEMA_VERSION,
  parseKind,
  validate,
} from "../src/protocol";

const here = dirname(fileURLToPath(import.meta.url));
const gatewayDir = resolve(here, "../..");
const read = (rel: string) => readFileSync(resolve(gatewayDir, rel), "utf8");

const viewModelJava = read("src/megamek/gateway/ViewModel.java");
const framesJava = read("src/megamek/gateway/Frames.java");
const builderJava = read("src/megamek/gateway/ViewModelBuilder.java");
const contractTestJava = read("unittests/megamek/gateway/ViewModelBuilderTest.java");
const commandsJava = read("src/megamek/gateway/Commands.java");

interface JavaRecord {
  name: string;
  include: string | null;
  components: { type: string; name: string }[];
}

/** Splits on commas that are not inside generic angle brackets. */
function splitTopLevel(params: string): string[] {
  const parts: string[] = [];
  let depth = 0;
  let current = "";
  for (const ch of params) {
    if (ch === "<") depth++;
    if (ch === ">") depth--;
    if (ch === "," && depth === 0) {
      parts.push(current);
      current = "";
    } else {
      current += ch;
    }
  }
  if (current.trim()) parts.push(current);
  return parts.map((p) => p.trim()).filter(Boolean);
}

function parseRecords(java: string): JavaRecord[] {
  const records: JavaRecord[] = [];
  const re = /(?:@JsonInclude\(JsonInclude\.Include\.(\w+)\)\s*)?public record (\w+)\(([^)]*)\)/g;
  for (const m of java.matchAll(re)) {
    const components = splitTopLevel(m[3]!).map((param) => {
      const tokens = param.replace(/@\w+(\([^)]*\))?\s*/g, "").trim().split(/\s+/);
      const name = tokens.pop()!;
      return { type: tokens.join(" "), name };
    });
    records.push({ name: m[2]!, include: m[1] ?? null, components });
  }
  return records;
}

const PRIMITIVES = new Set(["int", "long", "double", "float", "short", "byte", "boolean"]);

/** Java component type -> the descriptor base kind ("number", "string", "boolean", record name, plus "[]"). */
function javaKind(type: string): { base: string; array: boolean; primitive: boolean } {
  const list = /^List<(\w+)>$/.exec(type);
  if (list) return { ...javaKind(list[1]!), array: true, primitive: false };
  switch (type) {
    case "int":
    case "long":
    case "double":
    case "float":
    case "short":
    case "byte":
    case "Integer":
    case "Long":
    case "Double":
      return { base: "number", array: false, primitive: PRIMITIVES.has(type) };
    case "boolean":
    case "Boolean":
      return { base: "boolean", array: false, primitive: type === "boolean" };
    case "String":
      return { base: "string", array: false, primitive: false };
    default:
      return { base: type, array: false, primitive: false };
  }
}

/** Checks every Java record of a file against a TypeScript descriptor map. */
function checkRecords(file: string, javaRecords: JavaRecord[], descriptors: Record<string, Record<string, string>>): void {
  describe(`${file} records`, () => {
    it("parses the records", () => {
      expect(javaRecords.map((r) => r.name).sort()).toEqual(Object.keys(descriptors).sort());
    });

    for (const record of javaRecords) {
      it(`${record.name} matches src/protocol.ts`, () => {
        const ts = descriptors[record.name];
        expect(ts, `no descriptor for ${record.name}`).toBeDefined();
        // Same fields in the same order (Jackson writes record components in declaration order).
        expect(Object.keys(ts!)).toEqual(record.components.map((c) => c.name));
        for (const c of record.components) {
          const expected = javaKind(c.type);
          const actual = parseKind(ts![c.name]!);
          expect(`${actual.base}${actual.array ? "[]" : ""}`, `${record.name}.${c.name} (${c.type})`).toBe(
            `${expected.base}${expected.array ? "[]" : ""}`,
          );
          if (expected.primitive) {
            expect(actual.optional || actual.nullable, `${record.name}.${c.name} is a Java primitive`).toBe(false);
          }
          // NON_NULL records omit nulls (use "?"), ALWAYS records send them (use "|null"); never the other way round.
          if (record.include === "NON_NULL") expect(actual.nullable, `${record.name}.${c.name}`).toBe(false);
          else expect(actual.optional, `${record.name}.${c.name}`).toBe(false);
        }
      });
    }
  });
}

checkRecords("ViewModel.java", parseRecords(viewModelJava), RECORDS);
checkRecords("Commands.java", parseRecords(commandsJava), COMMAND_RECORDS);

describe("Commands.java request types", () => {
  it("CommandHandler.TYPES lists exactly the request records", () => {
    const handler = read("src/megamek/gateway/CommandHandler.java");
    const types = /TYPES = List\.of\(([^)]*)\)/.exec(handler)?.[1] ?? "";
    const listed = [...types.matchAll(/"(\w+)"/g)].map((m) => m[1]!).sort();
    // Request records are the NON_NULL ones with a `type` (absent fields are optional); replies are ALWAYS. A NON_NULL
    // record without a `type` is part of a request (0.9 DeclaredFire), not a request of its own.
    const requests = parseRecords(commandsJava)
      .filter((r) => r.include === "NON_NULL" && r.components[0]?.name === "type")
      .map((r) => r.name[0]!.toLowerCase() + r.name.slice(1))
      .sort();
    expect(requests.length).toBeGreaterThan(0);
    expect(listed).toEqual(requests);
  });
});

describe("Java wire-contract test (ViewModelBuilderTest.jsonMatchesTheDocumentedSchema)", () => {
  const start = contractTestJava.indexOf("void jsonMatchesTheDocumentedSchema");
  const end = contractTestJava.indexOf("private static Set<String> fieldNames", start);
  const body = contractTestJava.slice(start, end);
  // Which JSON node each asserted field set belongs to, keyed by "<variable>.<last get("...")>" of the fieldNames(...)
  // argument: `root` is the state frame, `boardFrame` the board frame.
  const nodeToRecord: Record<string, keyof typeof RECORDS> = {
    root: "State",
    "root.boards": "BoardSummary",
    "root.players": "PlayerView",
    "root.units": "UnitView",
    "root.locations": "LocationView",
    "root.turns": "TurnView",
    "root.crits": "CritView",
    "root.events": "EventView",
    "root.minefields": "MinefieldView",
    "root.hits": "HitView",
    "root.heatRisks": "HeatRiskView",
    "root.initiative": "InitiativeView",
    "root.move": "Movement",
    "root.pilot": "Pilot",
    "root.attacks": "AttackView",
    "root.victory": "VictoryView",
    "root.log": "LogEntry",
    boardFrame: "Boards",
    "boardFrame.boards": "BoardView",
    "boardFrame.hexes": "HexView",
  };
  const assertions = [...body.matchAll(/assertEquals\(Set\.of\(([^)]*)\),\s*fieldNames\(([^;]*)\);/g)].map((m) => {
    const fields = [...m[1]!.matchAll(/"(\w+)"/g)].map((f) => f[1]!);
    const variable = /^\s*(\w+)/.exec(m[2]!)?.[1] ?? "";
    const gets = [...m[2]!.matchAll(/get\("(\w+)"\)/g)].map((g) => g[1]!);
    return { fields, node: gets.length ? `${variable}.${gets.at(-1)}` : variable };
  });

  it("still asserts the same set of JSON nodes", () => {
    expect(start).toBeGreaterThan(-1);
    expect(assertions.map((a) => a.node).sort()).toEqual(Object.keys(nodeToRecord).sort());
  });

  for (const [node, record] of Object.entries(nodeToRecord)) {
    it(`field set for ${record} equals src/protocol.ts`, () => {
      const assertion = assertions.find((a) => a.node === node);
      expect(assertion, `no fieldNames assertion for node '${node}'`).toBeDefined();
      expect([...assertion!.fields].sort()).toEqual(Object.keys(RECORDS[record]).sort());
    });
  }
});

describe("Frames.java", () => {
  const putsOf = (method: string) => {
    const start = framesJava.indexOf(`public static String ${method}(`);
    const end = framesJava.indexOf("return toJson(frame);", start);
    expect(start, method).toBeGreaterThan(-1);
    return [...framesJava.slice(start, end).matchAll(/frame\.put\("(\w+)"/g)].map((m) => m[1]!);
  };

  it("hello fields", () => expect(putsOf("hello")).toEqual(Object.keys(FRAMES.hello)));
  it("joined fields", () => expect(putsOf("joined")).toEqual(Object.keys(FRAMES.joined)));
  it("left fields", () => expect(putsOf("left")).toEqual(Object.keys(FRAMES.left)));
  it("conceded fields", () => expect(putsOf("conceded")).toEqual(Object.keys(FRAMES.conceded)));
  it("error fields", () => expect(putsOf("error")).toEqual(Object.keys(FRAMES.error)));
  it("pong frame", () => {
    expect(framesJava).toContain('return "{\\"type\\":\\"pong\\"}";');
    expect(Object.keys(FRAMES.pong)).toEqual(["type"]);
  });
  it("protocol id", () => expect(framesJava).toContain(`PROTOCOL = "${PROTOCOL}"`));
  it("schema version", () => expect(builderJava).toContain(`SCHEMA_VERSION = ${SCHEMA_VERSION};`));
});

describe("captured sample frames", () => {
  it("docs/sample-state-frame.json validates against the descriptors", () => {
    const frame: unknown = JSON.parse(read("docs/sample-state-frame.json"));
    expect(validate(frame, "State")).toEqual([]);
  });

  it("docs/sample-board-frame.json validates against the descriptors", () => {
    const frame: unknown = JSON.parse(read("docs/sample-board-frame.json"));
    expect(validate(frame, "Boards")).toEqual([]);
  });

  it("the sample state frame names the sample board frame's revision", () => {
    const state = JSON.parse(read("docs/sample-state-frame.json")) as { boardRevision: number; gameId: string };
    const board = JSON.parse(read("docs/sample-board-frame.json")) as { revision: number; gameId: string };
    expect(state.boardRevision).toBe(board.revision);
    expect(state.gameId).toBe(board.gameId);
  });

  it("validation reports drift", () => {
    const frame = JSON.parse(read("docs/sample-state-frame.json")) as Record<string, unknown>;
    frame["newField"] = 1;
    delete frame["round"];
    (frame["units"] as Record<string, unknown>[])[0]!["heat"] = "hot";
    expect(validate(frame, "State")).toEqual([
      "State.newField: unexpected field",
      "State.round: missing",
      "State.units[0].heat: expected number, got string",
    ]);
  });
});
