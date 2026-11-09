// MegaMek web client - the strip's Undo / Done / Leave game: enabled and disabled per phase and role (UX U3).
// GPLv3, part of MegaMek.
import { describe, expect, it } from "vitest";
import { actionStates, type ActionInput } from "../src/guide/actions";

const seat = (extra: Partial<ActionInput> = {}): ActionInput => ({
  seated: true,
  connected: true,
  mode: "waiting",
  step: "none",
  phase: "movement",
  canUndo: false,
  unit: "Wolverine WVR-6R",
  chosen: 0,
  acting: null,
  conceded: false,
  back: null,
  ...extra,
});

describe("Done", () => {
  it("is hidden for spectators and explains itself when it can't be used", () => {
    expect(actionStates(seat({ seated: false, mode: "spectating" })).done.shown).toBe(false);
    const waiting = actionStates(seat({ mode: "waiting", phase: "movement", acting: "Princess" })).done;
    expect(waiting).toMatchObject({ shown: true, enabled: false, title: "Not your turn — waiting for Princess." });
    expect(actionStates(seat({ mode: "waiting", phase: "end_report" })).done.title).toContain("waiting for the other players");
    expect(actionStates(seat({ mode: "movement", step: "pick-entry", connected: false })).done.title).toContain("Not connected");
    expect(actionStates(seat({ mode: "firing", step: "aim", chosen: 2, conceded: true })).done.enabled).toBe(false);
  });

  it("deployment: only once a hex is picked", () => {
    expect(actionStates(seat({ mode: "deployment", phase: "deployment", step: "pick-unit", unit: null })).done).toMatchObject({
      enabled: false,
      title: "Choose one of your units first.",
    });
    expect(actionStates(seat({ mode: "deployment", phase: "deployment", step: "pick-hex" })).done.title).toBe(
      "Click a highlighted hex to place Wolverine WVR-6R first.",
    );
    expect(actionStates(seat({ mode: "deployment", phase: "deployment", step: "placed" })).done).toMatchObject({
      enabled: true,
      hint: "deploy",
    });
  });

  it("movement: walk-on entry, a legal planned move — not a preview, an illegal path or one in progress", () => {
    const at = (step: ActionInput["step"]) => actionStates(seat({ mode: "movement", step })).done;
    expect(at("pick-entry").enabled).toBe(false);
    expect(at("entry-placed")).toMatchObject({ enabled: true, hint: "enter" });
    expect(at("pick-destination")).toMatchObject({ enabled: false, title: expect.stringContaining("Stand still") });
    expect(at("planning").enabled).toBe(false);
    expect(at("planned-illegal").enabled).toBe(false);
    expect(at("planned")).toMatchObject({ enabled: true, hint: "move" });
    expect(at("sending")).toMatchObject({ enabled: false, title: "Sending your order…" });
  });

  it("firing and physical: once something is chosen; says how many weapons", () => {
    expect(actionStates(seat({ mode: "firing", phase: "firing", step: "pick-target" })).done.enabled).toBe(false);
    expect(actionStates(seat({ mode: "firing", phase: "firing", step: "aim-none" })).done.enabled).toBe(false);
    expect(actionStates(seat({ mode: "firing", phase: "firing", step: "aim", chosen: 3 })).done).toMatchObject({
      enabled: true,
      hint: "fire 3",
      title: "Fire 3 weapons (Enter).",
    });
    expect(actionStates(seat({ mode: "firing", phase: "firing", step: "aim", chosen: 1 })).done.title).toBe("Fire 1 weapon (Enter).");
    // M2 (0.9): laying minefields once one is placed; clearing a minefield once its odds are on show.
    expect(actionStates(seat({ mode: "minefields", phase: "deploy_minefields", step: "mine-pick" })).done.enabled).toBe(false);
    expect(actionStates(seat({ mode: "minefields", phase: "deploy_minefields", step: "mines-placed", chosen: 2 })).done).toMatchObject({
      enabled: true,
      hint: "lay 2",
      title: "Lay the 2 minefields you placed (Enter).",
    });
    expect(actionStates(seat({ mode: "movement", phase: "movement", step: "clear-mine", unit: "Foot Platoon" })).done).toMatchObject({
      enabled: true,
      hint: "clear",
    });
    // M1 (0.9): held weapons fire with Done even with no current target picked.
    expect(actionStates(seat({ mode: "firing", phase: "firing", step: "held", chosen: 4 })).done).toMatchObject({
      enabled: true,
      hint: "fire 4",
      title: "Fire the 4 held weapons at their targets (Enter).",
    });
    expect(actionStates(seat({ mode: "physical", phase: "physical", step: "aim" })).done).toMatchObject({ enabled: true, hint: "attack" });
    expect(actionStates(seat({ mode: "physical", phase: "physical", step: "pick-target" })).done.enabled).toBe(false);
  });

  it("report phases, the lobby, victory and pass phases: always available, with what it means", () => {
    expect(actionStates(seat({ mode: "acknowledge", phase: "firing_report" })).done).toMatchObject({
      enabled: true,
      hint: "next",
      title: "Finished with the firing report — tell the server you're done (Enter).",
    });
    expect(actionStates(seat({ mode: "acknowledge", phase: "lounge" })).done.hint).toBe("ready");
    expect(actionStates(seat({ mode: "acknowledge", phase: "victory" })).done.hint).toBe("close");
    expect(actionStates(seat({ mode: "pass", phase: "targeting", step: "pass" })).done).toMatchObject({ enabled: true, hint: "pass" });
    expect(actionStates(seat({ mode: "pass", phase: "targeting", step: "no-actors" })).done.enabled).toBe(false);
  });
});

describe("Undo", () => {
  it("is enabled only with an unsent plan, and says why not otherwise", () => {
    expect(actionStates(seat({ seated: false, mode: "spectating" })).undo.shown).toBe(false);
    expect(actionStates(seat({ mode: "movement", step: "planned", canUndo: true })).undo).toMatchObject({
      enabled: true,
      title: "Drop this plan — nothing has been sent yet (Esc).",
    });
    expect(actionStates(seat({ mode: "movement", step: "pick-destination" })).undo.title).toContain("Nothing planned yet");
    expect(actionStates(seat({ mode: "movement", step: "sending" })).undo.title).toContain("can't be taken back");
    expect(actionStates(seat({ mode: "waiting" })).undo.title).toContain("isn't your turn");
    expect(actionStates(seat({ mode: "acknowledge", phase: "end_report" })).undo.enabled).toBe(false);
  });
});

describe("Leave game", () => {
  it("uses the launcher link when there is one, else the seat's leave; spectators without a launcher don't see it", () => {
    expect(actionStates(seat({ back: "← Back to the campaign manager" })).leave).toMatchObject({
      shown: true,
      enabled: true,
      title: "← Back to the campaign manager — leave the game page (your seat is kept for a couple of minutes).",
    });
    expect(actionStates(seat()).leave).toMatchObject({ shown: true, enabled: true, title: expect.stringContaining("Give your seat back") });
    expect(actionStates(seat({ seated: false, mode: "spectating", back: "← Back to S7" })).leave.title).toBe("← Back to S7 — leave the game page.");
    expect(actionStates(seat({ seated: false, mode: "spectating" })).leave.shown).toBe(false);
  });
});
