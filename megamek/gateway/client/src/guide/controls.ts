// MegaMek web client - the controls registry: every mouse and keyboard control, grouped by phase. GPLv3, part of
// MegaMek.
//
// One data structure for two jobs: the help panel renders it, and main.ts binds the keyboard from it (keyAction()
// maps a key press to a control id, and main.ts must handle exactly the ids that have keys — the compiler checks
// that). A key therefore can't work without being in the help, nor be in the help without working.
//
// To add an action later: add its entry here (keys, the on-screen control, what it does) and, if it has keys, its
// handler in main.ts. Copy uses the guidance markup: [Key], **bold**.

export type ControlGroup = "anytime" | "deployment" | "movement" | "firing" | "physical" | "reports" | "board" | "replay" | "game";

export interface ControlDef {
  readonly id: string;
  /** Help sections it is listed in (the first is its home). */
  readonly groups: readonly ControlGroup[];
  /** Keys bound to it: "R", "Shift+R", "Enter", "Esc", "Space", "←", "→", "+", "?"… */
  readonly keys?: readonly string[];
  /** Show another control's keys (e.g. a phase's commit is Enter), without a binding of its own. */
  readonly sameKeys?: string;
  /** The mouse / on-screen way to do it. */
  readonly mouse?: string;
  readonly does: string;
}

export const GROUPS: readonly { group: ControlGroup; title: string; purpose?: string }[] = [
  {
    group: "anytime",
    title: "Any time",
    purpose: "The strip under the header always says what to do next. Plan with the mouse, then commit with **Done** or [Enter].",
  },
  {
    group: "deployment",
    title: "Deployment",
    purpose:
      "Put your units on the map in your deployment zone. In most bouts there is no separate phase: units walk on during the first movement turn, with the same controls. When the bout gives you minefields, you lay them first, in a phase of their own.",
  },
  {
    group: "movement",
    title: "Movement",
    purpose:
      "Players take turns moving one unit at a time; the side that lost initiative moves first. How far and how you move changes to-hit numbers for and against you, and the heat you build.",
  },
  {
    group: "firing",
    title: "Firing",
    purpose:
      "Each unit declares its weapon attacks. All fire is resolved together at the end of the phase, so the order doesn't matter. A unit can split its fire between targets: the first in its forward arc is the primary, the others are harder to hit.",
  },
  {
    group: "physical",
    title: "Physical attacks",
    purpose: "Units next to an enemy can punch, kick or push it. Resolved together at the end of the phase.",
  },
  {
    group: "reports",
    title: "Reports & end of round",
    purpose:
      "Initiative, each phase's results and the end of the round (heat, damage) are reported in the game log. Read them, then press **Done** ([Enter]); the game moves on when every player has.",
  },
  { group: "board", title: "The board" },
  { group: "replay", title: "Watching & replay" },
  { group: "game", title: "Your seat & leaving" },
];

export const CONTROLS = [
  // Any time
  { id: "help", groups: ["anytime"], keys: ["?", "H"], mouse: "the **?** button", does: "Open or close this help." },
  {
    id: "confirm",
    groups: ["anytime"],
    keys: ["Enter"],
    mouse: "**Done**",
    does: "Carry out what you planned (deploy, move, fire, attack, pass) — or, in a report phase, say you've read it.",
  },
  {
    id: "cancel",
    groups: ["anytime"],
    keys: ["Esc"],
    mouse: "**Undo**",
    does: "Drop the plan you haven't sent yet. Orders already sent can't be taken back. With nothing planned, deselects the unit.",
  },
  {
    id: "select-unit",
    groups: ["anytime"],
    mouse: "Click your unit (dashed ring) or its button in **Orders**",
    does: "Choose the unit to give orders to (picked for you when you have only one).",
  },
  { id: "pass", groups: ["anytime"], sameKeys: "confirm", mouse: "**Pass**", does: "End a unit's turn in a phase the web client has no orders for yet." },

  // Deployment and movement, interleaved so both sections list their steps in play order (a section shows its
  // controls in this array's order).
  { id: "deploy-hex", groups: ["deployment"], mouse: "Click a highlighted (blue) hex", does: "Place the unit there, facing the middle of the map." },
  {
    id: "move-envelope",
    groups: ["movement"],
    mouse: "Select your unit",
    does: "Its reachable hexes light up — green walk, yellow run, blue jump — with the MP each costs.",
  },
  { id: "move-gear", groups: ["movement"], mouse: "**Walk/Run**, **Backwards**, **Jump**", does: "Choose how to move (the coloured hexes follow)." },
  { id: "move-preview", groups: ["movement"], mouse: "Hover a coloured hex", does: "Show the engine's path there." },
  { id: "move-plan", groups: ["movement"], mouse: "Click a coloured hex", does: "Plan the move; click the same hex again to turn." },
  {
    id: "step-forward",
    groups: ["movement"],
    keys: ["W"],
    mouse: "**↑ Step**",
    does: "One step forward. Orders shows the MP used and left after every step, and any piloting roll.",
  },
  { id: "step-back", groups: ["movement"], keys: ["S"], mouse: "**↓ Back**", does: "One step backwards." },
  {
    id: "undo-step",
    groups: ["movement"],
    keys: ["Backspace"],
    mouse: "**⌫**",
    does: "Take back the last step (or the clicked leg). A clicked hex goes on from where the steps end.",
  },
  { id: "rotate-right", groups: ["deployment", "movement"], keys: ["R"], mouse: "**↻**", does: "Turn clockwise: the unit being placed, a planned move's final facing, or one turn step." },
  { id: "rotate-left", groups: ["deployment", "movement"], keys: ["Shift+R"], mouse: "**↺**", does: "Turn anticlockwise." },
  {
    id: "deploy-confirm",
    groups: ["deployment"],
    sameKeys: "confirm",
    mouse: "**Done**, **Deploy** or **Enter only**",
    does: "Put it there. Walking on, you can instead click a coloured hex to move on in.",
  },
  { id: "deploy-undo", groups: ["deployment"], sameKeys: "cancel", mouse: "**Undo** or **Clear**", does: "Pick another hex." },
  {
    id: "mine-type",
    groups: ["deployment"],
    mouse: "A minefield type in **Orders** (with how many are left), and **Density**",
    does: "Choose what to lay next: the type and its density (the damage it does, 5–30); a vibrabomb also gets the weight that sets it off.",
  },
  {
    id: "mine-place",
    groups: ["deployment"],
    mouse: "Click a hex",
    does: "Place a minefield there; click it again to take it back. Your minefields show as badges in your colour; an opponent's only once it is found or set off.",
  },
  {
    id: "mine-confirm",
    groups: ["deployment"],
    sameKeys: "confirm",
    mouse: "**Done** or **Lay**",
    does: "Lay the placed minefields (the server places them; any you don't place are lost). **Lay none** skips; [Esc] takes the last one back.",
  },
  { id: "move-confirm", groups: ["movement"], sameKeys: "confirm", mouse: "**Done** or **Move**", does: "Send the move." },
  { id: "move-still", groups: ["movement"], mouse: "**Stand still**", does: "End the unit's movement without moving." },
  {
    id: "stance",
    groups: ["movement"],
    mouse: "**Go prone**, **Stand up**, **Careful stand**, **Hull down**",
    does: "Change stance as a step of the move (what the rules allow where the path ends); Orders shows its MP and any piloting roll.",
  },
  {
    id: "charge",
    groups: ["movement"],
    mouse: "**Charge** (or **DFA** when jumping), then click an enemy",
    does: "Ram (or jump onto) an enemy that has already moved: the engine shows the odds and damage; Enter moves and declares it.",
  },
  {
    id: "unjam",
    groups: ["movement"],
    mouse: "**Unjam**",
    does: "Spend the turn clearing a jammed autocannon (offered when one is jammed); the attempt is rolled after firing.",
  },
  {
    id: "clear-mine",
    groups: ["movement"],
    mouse: "**Clear … minefield**",
    does: "Infantry in a mined hex: spend the turn clearing the minefield. Orders shows the roll that clears it and the roll that sets it off; Enter goes ahead.",
  },
  { id: "move-undo", groups: ["movement"], sameKeys: "cancel", mouse: "**Undo** or **Clear**", does: "Drop the planned path." },

  // Firing and physical attacks
  {
    id: "fire-target",
    groups: ["firing"],
    mouse: "Click an enemy unit",
    does: "See your to-hit number for every weapon (hover a row for the modifiers).",
  },
  { id: "fire-weapons", groups: ["firing"], mouse: "Tick weapons in **Orders**", does: "Choose what fires; usable weapons start ticked." },
  {
    id: "torso-twist",
    groups: ["firing"],
    mouse: "**↶ Twist** / **Twist ↷**, or **Flip arms**",
    does: "Turn the torso a hexside (or flip the arms) for this attack: the engine's to-hit numbers and the arc on the board follow.",
  },
  {
    id: "weapon-mode",
    groups: ["firing"],
    mouse: "The mode menu in a weapon's row",
    does: "Switch its mode (rate of fire, …): the engine's to-hit and heat follow. Some modes change only next round.",
  },
  { id: "weapon-ammo", groups: ["firing"], mouse: "The ammo menu in a weapon's row", does: "Load it from another bin (e.g. slug or cluster)." },
  {
    id: "aim-shot",
    groups: ["firing"],
    mouse: "Click a location on the target's doll",
    does: "Aim at it — offered when the target can't move or your targeting computer is set to aim; the weapons that can aim get a ✓.",
  },
  {
    id: "called-shot",
    groups: ["firing"],
    mouse: "**High**, **Low**, **Left**, **Right**",
    does: "Call the shot (TacOps option): +3 to-hit, and it steers where the hit lands.",
  },
  {
    id: "fire-hold",
    groups: ["firing"],
    keys: ["T"],
    mouse: "**+ Target**",
    does: "Hold the ticked weapons for this target and click another enemy to fire at it too. The engine's numbers then show which target is primary and the secondary-target modifier on the others; click a held target to change it.",
  },
  { id: "fire-confirm", groups: ["firing"], sameKeys: "confirm", mouse: "**Done** or **Fire**", does: "Declare the attack (with any held weapons)." },
  {
    id: "physical-target",
    groups: ["physical"],
    mouse: "Click an adjacent enemy",
    does: "See punch, kick and push with to-hit and damage; the likeliest hit is pre-selected.",
  },
  {
    id: "physical-club",
    groups: ["physical"],
    mouse: "**club** in the options",
    does: "Swing a club or hatchet the unit carries (it appears when it has one); push is there too.",
  },
  { id: "physical-confirm", groups: ["physical"], sameKeys: "confirm", mouse: "**Done** or **Attack**", does: "Make the attack." },
  { id: "fire-none", groups: ["firing", "physical"], mouse: "**No attack**", does: "This unit doesn't attack this phase." },
  { id: "fire-undo", groups: ["firing", "physical"], sameKeys: "cancel", mouse: "**Undo**", does: "Pick another target." },

  // Reports
  { id: "report-done", groups: ["reports"], sameKeys: "confirm", mouse: "**Done**", does: "Say you've read the report." },
  { id: "report-log", groups: ["reports"], mouse: "The **Game log** panel", does: "Every round's reports, newest at the bottom." },

  // Board
  { id: "pan", groups: ["board"], mouse: "Drag (two fingers on a trackpad)", does: "Pan the map." },
  { id: "zoom-in", groups: ["board"], keys: ["+", "="], mouse: "wheel, pinch or **+**", does: "Zoom in." },
  { id: "zoom-out", groups: ["board"], keys: ["-"], mouse: "**−**", does: "Zoom out." },
  { id: "zoom-fit", groups: ["board"], keys: ["0"], mouse: "double-click or **⤢**", does: "Fit the whole map." },
  { id: "fire-lines", groups: ["board", "firing"], keys: ["F"], mouse: "**Fire**", does: "Show or hide fire lines and hit flashes." },
  { id: "unit-info", groups: ["board"], mouse: "Click any unit, or a row in **Units**", does: "Show its armour, heat, pilot and this round's attacks." },
  { id: "hex-info", groups: ["board"], mouse: "Hover a hex", does: "Show its number, level, terrain, any minefield you know of, and who is there (bottom left)." },
  {
    id: "mines",
    groups: ["board"],
    mouse: "Small badges in a hex",
    does: "Minefields you know of: the type's letter (C conventional, D command-detonated, V vibrabomb, A active, I inferno, …) in the owner's colour, with the density.",
  },

  // Watching & replay
  { id: "replay-slider", groups: ["replay"], mouse: "The replay slider (top)", does: "Look back through this game; the live game carries on." },
  { id: "replay-back", groups: ["replay"], keys: ["←"], does: "Step one frame back in the replay." },
  { id: "replay-forward", groups: ["replay"], keys: ["→"], mouse: "**▶|**", does: "Step forward — or, live, show the next queued frame." },
  { id: "live", groups: ["replay"], keys: ["L"], mouse: "**Live ⏭**", does: "Back to the live game, skipping any queued frames." },
  { id: "pause", groups: ["replay"], keys: ["Space"], mouse: "**❚❚**", does: "Pause or resume showing incoming frames." },
  { id: "pace", groups: ["replay"], mouse: "The pace menu", does: "How fast queued frames are shown (live = as they come)." },

  // Seat & leaving
  { id: "take-seat", groups: ["game"], mouse: "**Play as** (top right)", does: "Take an open player's seat; you then see only what that player sees." },
  {
    id: "leave-game",
    groups: ["game"],
    mouse: "**Leave game**",
    does: "Go back to the page that opened the game (your seat is kept a couple of minutes) — or, without one, give your seat back.",
  },
  { id: "leave-seat", groups: ["game"], mouse: "**Leave** (top right)", does: "Give your seat back and watch instead." },
  { id: "concede", groups: ["game"], mouse: "**Concede**", does: "Give up the game: your opponent wins and the result is reported. Can't be undone." },
  { id: "resync", groups: ["game"], mouse: "**Resync**", does: "Ask the server to send the game state again." },
] as const satisfies readonly ControlDef[];

type KeyedControl = Extract<(typeof CONTROLS)[number], { keys: readonly string[] }>;
/** Ids of the controls with keys: main.ts handles exactly these. */
export type KeyAction = KeyedControl["id"];

const KEY_NAMES: Readonly<Record<string, string>> = { Escape: "Esc", " ": "Space", ArrowLeft: "←", ArrowRight: "→", Enter: "Enter" };

/** A key press in the registry's notation ("R", "Esc", "Space", "←", "?"). */
export function keyName(key: string): string {
  return KEY_NAMES[key] ?? (key.length === 1 ? key.toUpperCase() : key);
}

const BINDINGS = new Map<string, KeyAction>();
for (const c of CONTROLS) {
  if ("keys" in c) for (const k of c.keys) BINDINGS.set(k, c.id);
}

/**
 * The control a key press triggers, or null. Shift+letter first looks for a "Shift+X" binding and otherwise falls
 * back to the plain letter (Shift+L is L, Shift+R is its own control); shift is ignored for symbols ("?", "+").
 */
export function keyAction(e: { key: string; shiftKey: boolean }): KeyAction | null {
  const name = keyName(e.key);
  if (e.shiftKey && /^[A-Z]$/.test(name)) {
    const shifted = BINDINGS.get(`Shift+${name}`);
    if (shifted) return shifted;
  }
  return BINDINGS.get(name) ?? null;
}

/** The keys shown for a control: its own, or those of the control it borrows them from. */
export function keysOf(control: ControlDef): readonly string[] {
  if (control.keys) return control.keys;
  if (!control.sameKeys) return [];
  const other: ControlDef | undefined = CONTROLS.find((c) => c.id === control.sameKeys);
  return other?.keys ?? [];
}

/** The help section a phase belongs to (the one the help panel opens at). */
export function groupForPhase(phase: string | null): ControlGroup {
  if (phase === "deployment" || phase === "movement" || phase === "firing" || phase === "physical") return phase;
  if (phase === "deploy_minefields") return "deployment";
  if (phase === null || phase === "lounge") return "anytime";
  if (phase === "victory") return "game";
  return phase.endsWith("_report") || phase === "initiative" || phase === "end" ? "reports" : "anytime";
}
