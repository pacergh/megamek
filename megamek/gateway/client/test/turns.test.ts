// @vitest-environment happy-dom
// MegaMek web client - turn order and initiative (B2, protocol 0.8). GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { guidanceFor } from "../src/guide/guidance";
import { plain } from "../src/guide/markup";
import { ordersFor } from "../src/play/orders";
import { PlayersPanel } from "../src/playersPanel";
import type { InitiativeView, PlayerView, StateFrame, TurnView } from "../src/protocol";
import { initiativeSummary, turnOutlook } from "../src/readout/turns";

const player = (id: number, name: string, team = id): PlayerView => ({
  id,
  name,
  team,
  colour: id === 1 ? "red" : "blue",
  bot: false,
  observer: false,
  ghost: false,
  done: false,
});
const RED = player(1, "Blackhearts");
const BLUE = player(2, "Starlight Racers");

const turns = (...ids: number[]): TurnView[] => ids.map((playerId) => ({ playerId, unitId: null }));
const init = (teamId: number, playerIds: number[], rolls: number[], rank: number, unitId: number | null = null): InitiativeView => ({
  teamId,
  playerIds,
  unitId,
  rolls,
  text: rolls.join(" / "),
  rank,
});

function frame(phase: string, list: TurnView[] | undefined, index: number | undefined, initiative?: InitiativeView[]): StateFrame {
  const active = list && index !== undefined ? list[index]?.playerId : undefined;
  return {
    type: "state",
    schemaVersion: 2,
    seq: 1,
    gameId: "g",
    phase,
    round: 2,
    ...(active !== undefined ? { activePlayerId: active } : {}),
    boardRevision: 1,
    boards: [],
    players: [RED, BLUE],
    units: [],
    attacks: [],
    log: [],
    ...(list ? { turns: list } : {}),
    ...(index !== undefined ? { turnIndex: index } : {}),
    ...(initiative ? { initiative } : {}),
  };
}

describe("turnOutlook", () => {
  it("counts my turns left and says who I follow", () => {
    // Red lost initiative: Red, Blue, Red, Blue.
    const order = turns(1, 2, 1, 2);
    expect(turnOutlook(frame("movement", order, 0), 1)).toEqual({ mineLeft: 2, current: true, next: false, after: BLUE });
    expect(turnOutlook(frame("movement", order, 1), 1)).toMatchObject({ mineLeft: 1, current: false, next: true });
    expect(turnOutlook(frame("movement", order, 1), 2)).toMatchObject({ mineLeft: 2, current: true });
    expect(turnOutlook(frame("movement", turns(2, 2, 1), 0), 1)).toMatchObject({ next: false, after: BLUE, mineLeft: 1 });
    expect(turnOutlook(frame("movement", order, 3), 1)).toMatchObject({ mineLeft: 0, current: false, after: null });
  });

  it("is null without a list (older gateway), outside turn phases, or past the end", () => {
    expect(turnOutlook(frame("movement", undefined, undefined), 1)).toBeNull();
    expect(turnOutlook(frame("end_report", turns(1, 2), 0), 1)).toBeNull();
    expect(turnOutlook(frame("movement", turns(1, 2), 2), 1)).toBeNull();
  });
});

describe("initiativeSummary", () => {
  it("names the winner and who moves first", () => {
    const s = frame("initiative_report", turns(2, 1), undefined, [init(1, [1], [11], 1), init(2, [2], [7], 2)]);
    expect(initiativeSummary(s)).toBe("Blackhearts won initiative (11 vs 7) — Starlight Racers moves first.");
  });

  it("shows the deciding roll of a tie-break, and a tie the rolls didn't break", () => {
    const tieBroken = frame("movement", undefined, undefined, [init(2, [2], [8, 9], 1), init(1, [1], [8, 4], 2)]);
    expect(initiativeSummary(tieBroken)).toBe("Starlight Racers won initiative (9 vs 4) — Blackhearts moves first.");
    expect(initiativeSummary(frame("movement", undefined, undefined, [init(1, [1], [6], 1), init(2, [2], [6], 1)]))).toBe(
      "Initiative tied (6 vs 6).",
    );
    expect(initiativeSummary(frame("movement", undefined, undefined, []))).toBeNull();
  });

  it("names units under individual initiative (Solaris VII bouts)", () => {
    const s = frame("initiative_report", undefined, undefined, [init(2, [2], [9], 1, 201), init(1, [1], [6], 2, 101)]);
    s.units = [
      { id: 101, name: "Wolverine WVR-6R" },
      { id: 201, name: "Shadow Hawk SHD-2H" },
    ] as StateFrame["units"];
    expect(initiativeSummary(s)).toBe(
      "Shadow Hawk SHD-2H (Starlight Racers) won initiative (9 vs 6) — Wolverine WVR-6R (Blackhearts) moves first.",
    );
  });
});

describe("guidance turn-order line", () => {
  const detail = (s: StateFrame, me: number) => {
    const g = guidanceFor({
      connection: "open",
      state: s,
      playerId: me,
      mode: ordersFor(s, me).mode,
      step: "pick-destination",
      unit: { name: "Wolverine", unitType: "Mek" },
      replay: null,
      spectators: true,
      openSeats: false,
      conceded: false,
      victory: "",
      back: null,
    });
    return g.detail ? plain(g.detail) : null;
  };

  it("on my turn: how many of my units are left", () => {
    expect(detail(frame("movement", turns(1, 2, 1, 2), 0), 1)).toBe("2 of your units still to move this phase.");
    expect(detail(frame("movement", turns(1, 2, 1, 2), 2), 1)).toBe("Your last unit to move this phase.");
    expect(detail(frame("firing", turns(1, 2), 0), 1)).toBe("Your last unit to fire this phase.");
  });

  it("waiting: when I'm up, or that I'm done", () => {
    expect(detail(frame("movement", turns(2, 1), 0), 1)).toBe("You move next.");
    expect(detail(frame("movement", turns(2, 2, 1), 0), 1)).toBe("You move after Starlight Racers.");
    expect(detail(frame("movement", turns(1, 2), 1), 1)).toBe("Your units are done for this phase.");
  });

  it("nothing for spectators, report phases, or an older gateway", () => {
    expect(detail(frame("movement", undefined, undefined), 1)).toBeNull();
    expect(detail(frame("end_report", turns(1, 2), 1), 1)).toBeNull();
  });
});

describe("PlayersPanel", () => {
  it("shows initiative per player and the turn order, current turn ringed", () => {
    const panel = new PlayersPanel();
    panel.update(frame("movement", turns(1, 2, 1, 2), 1, [init(2, [2], [10], 1), init(1, [1], [5], 2)]));
    const tags = [...panel.section.querySelectorAll(".players .tag")].map((t) => t.textContent);
    expect(tags).toContain("init 10 ★");
    expect(tags).toContain("init 5");
    const chips = [...panel.section.querySelectorAll(".turn-chip")];
    expect(chips).toHaveLength(4);
    expect(chips.map((c) => c.className)).toEqual(["turn-chip played", "turn-chip current", "turn-chip", "turn-chip"]);
    expect((chips[1] as HTMLElement).title).toBe("2. Starlight Racers (now)");
    panel.update(frame("end_report", turns(1, 2), 1));
    expect((panel.section.querySelector(".turn-order") as HTMLElement).hidden).toBe(true);
  });
});
