// MegaMek web client - guidance strip copy: state -> message mapping (UX U1). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { GUIDE_TEXT, guidanceFor, type GuideInput } from "../src/guide/guidance";
import { parse, plain } from "../src/guide/markup";
import { ACTING_MODES, TURN_PHASES, ordersFor, type OrderMode, type PlanStep } from "../src/play/orders";
import type { PlayerView, StateFrame, UnitView, VictoryView } from "../src/protocol";

const player = (id: number, name: string, extra: Partial<PlayerView> = {}): PlayerView => ({
  id,
  name,
  team: id,
  colour: "red",
  bot: false,
  observer: false,
  ghost: false,
  done: false,
  ...extra,
});

const mek: Pick<UnitView, "name" | "unitType"> = { name: "Wolverine WVR-6R", unitType: "Mek" };

const frame = (phase: string, activePlayerId?: number, players = [player(1, "Red Team"), player(2, "Blue Team")], victory?: VictoryView): StateFrame => ({
  type: "state",
  schemaVersion: 2,
  seq: 1,
  gameId: "g",
  phase,
  round: 1,
  ...(activePlayerId !== undefined ? { activePlayerId } : {}),
  boardRevision: 1,
  boards: [{ id: 0, name: "b", width: 16, height: 17 }],
  players,
  units: [],
  attacks: [],
  ...(victory ? { victory } : {}),
  log: [],
});

/** A seated (or spectating) input whose order mode comes from orders.ts, as in the client. */
function input(state: StateFrame | null, playerId: number | null, extra: Partial<GuideInput> = {}): GuideInput {
  return {
    connection: "open",
    state,
    playerId,
    mode: ordersFor(state, playerId).mode,
    step: "pick-unit",
    unit: mek,
    replay: null,
    spectators: true,
    openSeats: false,
    conceded: false,
    victory: "",
    back: null,
    ...extra,
  };
}

const text = (i: GuideInput) => plain(guidanceFor(i).segments);

describe("markup", () => {
  it("parses key caps, bold and vars; var values are never read as markup", () => {
    expect(parse("Press [Enter] or **Done** for {who}.", { who: "[x] **y**" })).toEqual([
      { kind: "text", text: "Press " },
      { kind: "key", text: "Enter" },
      { kind: "text", text: " or " },
      { kind: "strong", text: "Done" },
      { kind: "text", text: " for [x] **y**." },
    ]);
    expect(parse("**{name}** waits", { name: "Blue" })[0]).toEqual({ kind: "strong", text: "Blue" });
    // An unknown var stays visible rather than silently disappearing.
    expect(plain(parse("Hi {nobody}"))).toBe("Hi {nobody}");
  });
});

describe("guidance: deployment (the headline fix)", () => {
  it("tells a first-time player exactly how to place their 'Mech", () => {
    const g = guidanceFor(input(frame("deployment", 1), 1, { step: "pick-hex" }));
    expect(g.tone).toBe("act");
    expect(g.label).toBe("Your turn");
    expect(plain(g.segments)).toBe(
      "Place your 'Mech — click a highlighted hex in your deployment zone, press R to turn it, Enter to confirm.",
    );
    expect(g.segments.filter((s) => s.kind === "key").map((s) => s.text)).toEqual(["R", "Enter"]);
  });

  it("says unit for non-'Mechs, then how to turn and confirm once a hex is picked", () => {
    expect(text(input(frame("deployment", 1), 1, { step: "pick-hex", unit: { name: "Demolisher", unitType: "Tank" } }))).toMatch(
      /^Place your unit — /,
    );
    const placed = text(input(frame("deployment", 1), 1, { step: "placed" }));
    expect(placed).toContain("Turn Wolverine WVR-6R with R / Shift+R");
    expect(placed).toContain("Enter or Done to deploy");
    expect(placed).toContain("Esc picks another hex");
    expect(text(input(frame("deployment", 1), 1, { step: "pick-unit", unit: null }))).toContain("choose the unit to place");
  });

  it("names who is deploying when it is not your turn", () => {
    expect(text(input(frame("deployment", 2), 1))).toBe("Waiting for Blue Team to deploy…");
  });
});

describe("guidance: your turn", () => {
  const turn = (phase: string, step: PlanStep) => text(input(frame(phase, 1), 1, { step }));

  it("movement: plan, turn, commit with Done/Enter, undo with Esc", () => {
    expect(turn("movement", "pick-destination")).toContain("hover a coloured hex");
    expect(turn("movement", "pick-destination")).toContain("Stand still");
    // Walk-on units (no deployment phase) get the same placing instruction as deployment.
    expect(turn("movement", "pick-entry")).toBe(
      "Place your 'Mech — click a highlighted hex in your deployment zone, press R to turn it, Enter to confirm.",
    );
    expect(turn("movement", "entry-placed")).toContain("Enter or Done to enter there and stop");
    const planned = turn("movement", "planned");
    expect(planned).toContain("Enter or Done to move");
    expect(planned).toContain("Esc drops the plan");
    expect(turn("movement", "planned-illegal")).toContain("can't make that move");
  });

  it("firing and physical: pick a target, choose, commit, undo", () => {
    expect(turn("firing", "pick-target")).toContain("click an enemy to see your to-hit numbers");
    expect(turn("firing", "aim")).toBe(
      "Tick the weapons to fire, then Enter or Done — or T to hold them and fire at another enemy too. Twist the torso to bring others to bear; Esc picks another target.",
    );
    expect(turn("firing", "aim-none")).toContain("No attack");
    // M1 (0.9): weapons held at a target; another may be added, or Done fires them all.
    const held = turn("firing", "held");
    expect(held).toContain("click another enemy to split your fire");
    expect(held).toContain("secondary targets are harder to hit");
    expect(held).toContain("Enter / Done to fire everything held");
    expect(turn("physical", "pick-target")).toContain("adjacent enemy to punch, kick or push");
    expect(turn("physical", "aim")).toContain("Enter or Done");
  });

  it("minefields (0.9): laying them in their phase, clearing one while moving", () => {
    expect(turn("deploy_minefields", "mine-pick")).toContain("choose a type and density in Orders, then click hexes");
    expect(turn("deploy_minefields", "mine-pick")).toContain("Lay none skips");
    expect(turn("deploy_minefields", "mines-placed")).toBe(
      "Place the rest, or press Enter or Done to lay these minefields. Esc takes the last one back.",
    );
    expect(turn("movement", "clear-mine")).toContain("Clearing the minefield where");
    // Minefield turns are the player's: no "your last unit" turn-order line (found live).
    const turns = [{ playerId: 1, unitId: null }, { playerId: 2, unitId: null }];
    const laying = guidanceFor(input({ ...frame("deploy_minefields", 1), turns, turnIndex: 0 }, 1, { mode: "minefields", step: "mine-pick" }));
    expect(laying.detail).toBeUndefined();
    // Someone else laying minefields.
    expect(text(input(frame("deploy_minefields", 2), 1, { mode: "waiting" }))).toBe("Waiting for Blue Team to lay minefields…");
  });

  it("phases without web orders say to pass; an order in flight says so", () => {
    expect(turn("targeting", "pass")).toBe(
      "Your turn in the targeting phase. The web client has no orders for it yet — press Enter or Done to pass.",
    );
    expect(turn("movement", "sending")).toContain("waiting for the server");
    expect(turn("firing", "no-actors")).toContain("None of your units can take orders");
  });
});

describe("guidance: report phases and waiting", () => {
  it("asks for Done in report phases, with a phase-specific line", () => {
    const g = guidanceFor(input(frame("initiative_report"), 1));
    expect(g.label).toBe("Press Done");
    expect(plain(g.segments)).toContain("Initiative rolled");
    expect(text(input(frame("end_report"), 1))).toContain("Done (Enter) starts the next round");
    expect(text(input(frame("targeting_report"), 1))).toBe("Targeting report — read the report in the log, then press Done (Enter).");
    expect(text(input(frame("lounge"), 1))).toContain("press Done (Enter) when you're ready");
  });

  it("never leaves a silent board: names who the game waits for", () => {
    expect(text(input(frame("movement", 2, [player(1, "Red"), player(2, "Princess", { bot: true })]), 1))).toBe(
      "Waiting for Princess (bot) to move…",
    );
    expect(text(input(frame("physical", 2), 1))).toBe("Waiting for Blue Team to make a physical attack…");
    expect(text(input(frame("movement"), 1))).toBe("Movement — waiting for the next turn…");
    const reading = frame("firing_report", undefined, [player(1, "Red", { done: true }), player(2, "Blue")]);
    expect(text(input(reading, 1))).toBe("Waiting for Blue to press Done…");
    const allDone = frame("end_report", undefined, [player(1, "Red", { done: true }), player(2, "Blue", { done: true })]);
    expect(text(input(allDone, 1))).toBe("End report — waiting for the server…");
  });
});

describe("guidance: spectators, replay, connection", () => {
  it("spectators are told they are watching and how to replay", () => {
    const g = guidanceFor(input(frame("movement", 1), null));
    expect(g.tone).toBe("watch");
    expect(plain(g.segments)).toBe("You're watching. Use the slider to replay.");
    expect(text(input(frame("movement", 1), null, { openSeats: true }))).toContain("choose a side in Play as");
    expect(text(input(frame("lounge"), null))).toBe("In the lobby — waiting for the game to start.");
    expect(text(input(null, null, { spectators: false }))).toContain("Spectating is off");
  });

  it("a replay says so, and still flags your live turn", () => {
    expect(text(input(frame("movement", 2), 1, { replay: "R0 · deployment" }))).toBe(
      "Replay: R0 · deployment. The live game carries on — press L or Live to return.",
    );
    const mine = guidanceFor(input(frame("movement", 1), 1, { replay: "R0 · deployment", step: "pick-destination" }));
    expect(mine.label).toBe("Your turn");
    expect(plain(mine.segments)).toContain("It's your turn in the live game — press L");
  });

  it("connection trouble comes first", () => {
    expect(guidanceFor(input(frame("movement", 1), 1, { connection: "closed" })).label).toBe("Offline");
    expect(text(input(null, 1, { connection: "connecting" }))).toBe("Connecting to the game server…");
    expect(text(input(null, 1))).toBe("Waiting for the game state…");
  });
});

describe("guidance: victory and leaving", () => {
  const won: VictoryView = { draw: false, playerId: 1, teamId: 1, winners: ["Red Team"] };
  const over = (v: VictoryView) => frame("victory", undefined, [player(1, "Red Team"), player(2, "Blue Team")], v);

  it("says who won and how to leave", () => {
    const g = guidanceFor(input(over(won), null, { victory: "Victory — Red Team (team 1)" }));
    expect(g.tone).toBe("over");
    expect(plain(g.segments)).toBe("Victory — Red Team (team 1). Close the tab when you're finished, or stay for the next game.");
    expect(text(input(over(won), 1, { victory: "Victory — Red Team (team 1)" }))).toBe(
      "Victory — Red Team (team 1) — you won! Done closes the results; Leave game gives your seat back.",
    );
    expect(text(input(over(won), 2, { victory: "Victory — Red Team (team 1)", back: "← Back to the campaign manager" }))).toBe(
      "Victory — Red Team (team 1) — you lost. Use ← Back to the campaign manager to return.",
    );
    // Team victory: a player on the winning team won even when the engine names no single player.
    const team: VictoryView = { draw: false, playerId: null, teamId: 2, winners: [] };
    expect(text(input(over(team), 2, { victory: "Victory — Blue Team (team 2)" }))).toContain("you won!");
    const draw: VictoryView = { draw: true, playerId: null, teamId: null, winners: [] };
    expect(text(input(over(draw), 1, { victory: "Game over — draw" }))).toMatch(/^Game over — draw\. /);
  });

  it("after conceding, says the game is ending and how to get back", () => {
    expect(text(input(frame("movement", 1), 1, { conceded: true, back: "← Back to S7" }))).toBe(
      "You conceded — the game ends in a moment. Use ← Back to S7 to return.",
    );
  });
});

describe("guidance: complete copy", () => {
  const phases = [...TURN_PHASES, "lounge", "initiative", "initiative_report", "movement_report", "firing_report", "physical_report", "end", "end_report", "victory"];
  const steps: PlanStep[] = ["none", "sending", "no-actors", "pick-unit", "pick-hex", "placed", "pick-entry", "entry-placed", "pick-destination", "planning", "planned", "planned-illegal", "stepped", "stepped-illegal", "melee-target", "melee-planned", "melee-illegal", "pick-target", "aim", "aim-none", "held", "mine-pick", "mines-placed", "clear-mine", "pass"];
  const modes: OrderMode[] = ["spectating", "waiting", "acknowledge", ...ACTING_MODES];

  it("every phase x mode x step x role has a non-empty message with no unfilled {var}", () => {
    let checked = 0;
    for (const phase of phases)
      for (const mode of modes)
        for (const step of steps)
          for (const playerId of [null, 1]) {
            for (const activePlayerId of [undefined, 1, 2]) {
              const t = text(input(frame(phase, activePlayerId), playerId, { mode, step, victory: "Victory — Red" }));
              expect(t.length, `${phase}/${mode}/${step}`).toBeGreaterThan(10);
              expect(t, `${phase}/${mode}/${step}`).not.toMatch(/\{\w+\}|undefined|null/);
              checked++;
            }
          }
    expect(checked).toBeGreaterThan(1000);
  });

  it("every template parses into balanced markup (no stray [ ] or **)", () => {
    const all: string[] = [];
    const walk = (v: unknown) => (typeof v === "string" ? all.push(v) : v && typeof v === "object" && Object.values(v).forEach(walk));
    walk(GUIDE_TEXT);
    expect(all.length).toBeGreaterThan(40);
    for (const t of all) {
      const rest = parse(t).filter((s) => s.kind === "text").map((s) => s.text).join("");
      expect(rest, t).not.toMatch(/\[|\]|\*\*/);
    }
  });
});

describe("guidance: turn-order line (0.8)", () => {
  it("every turn phase x mode x position in the turn list gives a complete line, or none", () => {
    let lines = 0;
    for (const phase of [...TURN_PHASES])
      for (const mode of ["waiting", ...ACTING_MODES] as OrderMode[])
        for (let index = 0; index < 4; index++) {
          const turns = [1, 2, 1, 2].map((playerId) => ({ playerId, unitId: null }));
          const state = { ...frame(phase, turns[index]?.playerId), turns, turnIndex: index };
          const g = guidanceFor(input(state, 1, { mode, step: "pick-unit" }));
          if (!g.detail) continue;
          lines++;
          expect(plain(g.detail), `${phase}/${mode}/${index}`).not.toMatch(/\{\w+\}|undefined|null/);
        }
    expect(lines).toBeGreaterThan(50);
  });
});
