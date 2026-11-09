// MegaMek web client - the strip's action buttons (Undo, Done, Leave game): shown, enabled, and what each would do
// right now — or why not. Pure, so the enabled/disabled logic is tested per phase and role. GPLv3, part of MegaMek.
//
// Done is enabled exactly when Enter would act (PlayController.confirm), Undo exactly when Esc would drop a plan
// (canUndo). The buttons call the same methods as the keys; nothing here sends anything of its own.
import { TURN_PHASES, phaseName, type OrderMode, type PlanStep } from "../play/orders";

export interface ActionInput {
  /** This connection holds a seat. */
  seated: boolean;
  connected: boolean;
  mode: OrderMode;
  step: PlanStep;
  phase: string | null;
  canUndo: boolean;
  /** The unit being given orders. */
  unit: string | null;
  /** Weapons ticked in the firing table. */
  chosen: number;
  /** Who the game is waiting for in a turn phase. */
  acting: string | null;
  conceded: boolean;
  /** The launcher link's text ("← Back to …") when the page was opened with ?return=. */
  back: string | null;
}

export interface ActionState {
  shown: boolean;
  enabled: boolean;
  /** A short word after the button's label saying what it does now ("move", "fire 3"), if any. */
  hint: string;
  /** Tooltip: what it does when enabled, why not when disabled. */
  title: string;
}

export interface Actions {
  done: ActionState;
  undo: ActionState;
  leave: ActionState;
}

const on = (hint: string, title: string): ActionState => ({ shown: true, enabled: true, hint, title });
const off = (title: string): ActionState => ({ shown: true, enabled: false, hint: "", title });
const hidden: ActionState = { shown: false, enabled: false, hint: "", title: "" };

function done(i: ActionInput): ActionState {
  if (!i.seated) return hidden;
  if (!i.connected) return off("Not connected to the server — reconnecting.");
  if (i.conceded) return off("You conceded — the game ends in a moment.");
  if (i.step === "sending") return off("Sending your order…");
  const unit = i.unit ?? "your unit";
  const phase = phaseName(i.phase ?? "");
  switch (i.mode) {
    case "acknowledge":
      if (i.phase === "lounge") return on("ready", "I'm ready to start (Enter).");
      if (i.phase === "victory") return on("close", "Close the results (Enter).");
      return on("next", `Finished with the ${phase} — tell the server you're done (Enter).`);
    case "waiting":
      if (i.phase !== null && TURN_PHASES.has(i.phase) && i.acting) return off(`Not your turn — waiting for ${i.acting}.`);
      return off("You're done with this phase — waiting for the other players.");
    case "pass":
      return i.step === "no-actors" ? off("None of your units can act right now.") : on("pass", "End this unit's turn without orders (Enter).");
    case "deployment":
      if (i.step === "placed") return on("deploy", `Deploy ${unit} here (Enter).`);
      if (i.step === "pick-hex") return off(`Click a highlighted hex to place ${unit} first.`);
      break;
    case "movement":
      if (i.step === "planned") return on("move", `Send this move for ${unit} (Enter).`);
      if (i.step === "entry-placed") return on("enter", `Bring ${unit} onto the map here and stop (Enter).`);
      if (i.step === "pick-entry") return off(`Click a highlighted hex to bring ${unit} on first.`);
      if (i.step === "pick-destination") return off("Click a coloured hex to plan a move first — or Stand still in Orders.");
      if (i.step === "planning") return off("Working out the path…");
      if (i.step === "planned-illegal") return off("The engine can't make that move — pick another hex or gear.");
      if (i.step === "stepped") return on("move", `Move ${unit} along these steps (Enter).`);
      if (i.step === "melee-planned") return on("attack", `Move ${unit} and declare the attack (Enter).`);
      if (i.step === "melee-target") return off("Click the enemy to attack (one that has finished moving).");
      if (i.step === "melee-illegal") return off("The engine says that attack can't be made — see Orders.");
      if (i.step === "stepped-illegal") return off("The engine can't take that step — Backspace takes it back.");
      if (i.step === "clear-mine") return on("clear", `Spend ${unit}'s turn clearing the minefield where it stands (Enter).`);
      break;
    case "minefields":
      if (i.step === "mines-placed") return on(`lay ${i.chosen}`, `Lay the ${i.chosen} minefield${i.chosen === 1 ? "" : "s"} you placed (Enter).`);
      return off("Click a hex to place a minefield first — or Lay none in Orders.");
    case "firing":
      if (i.step === "aim") return on(`fire ${i.chosen}`, `Fire ${i.chosen} weapon${i.chosen === 1 ? "" : "s"} (Enter).`);
      if (i.step === "held") return on(`fire ${i.chosen}`, `Fire the ${i.chosen} held weapon${i.chosen === 1 ? "" : "s"} at their targets (Enter).`);
      if (i.step === "aim-none") return off("Tick at least one weapon — or No attack in Orders.");
      if (i.step === "pick-target") return off("Click an enemy to pick a target first — or No attack in Orders.");
      break;
    case "physical":
      if (i.step === "aim") return on("attack", "Make this physical attack (Enter).");
      if (i.step === "aim-none") return off("No physical attack can reach that target — No attack in Orders.");
      if (i.step === "pick-target") return off("Click an adjacent enemy first — or No attack in Orders.");
      break;
    default:
      return hidden;
  }
  if (i.step === "no-actors") return off("None of your units can act right now.");
  return off("Choose one of your units first.");
}

function undo(i: ActionInput): ActionState {
  if (!i.seated) return hidden;
  if (i.canUndo) return on("", "Drop this plan — nothing has been sent yet (Esc).");
  if (i.step === "sending") return off("Your order is on its way — orders already sent can't be taken back.");
  if (i.mode === "waiting" || i.mode === "acknowledge") return off("Nothing to undo — it isn't your turn to give orders.");
  return off("Nothing planned yet — and orders already sent can't be taken back.");
}

function leave(i: ActionInput): ActionState {
  if (i.back) return on("", `${i.back} — leave the game page${i.seated ? " (your seat is kept for a couple of minutes)" : ""}.`);
  if (i.seated) return on("", "Give your seat back and watch instead; you can take it again while it's open.");
  return hidden;
}

export function actionStates(i: ActionInput): Actions {
  return { done: done(i), undo: undo(i), leave: leave(i) };
}
