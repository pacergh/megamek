# MegaMek web client — battlefield readout + player actions (B1–B4, A1–A6)

Branch `feature/web-client-play`, cut from `feature/web-client-ux` (34b5570531). Eleven commits: one per milestone,
then this report. Not pushed. Per-milestone reports: `WEBCLIENT-PLAY-B1-REPORT.md` … `-A6-REPORT.md`. Decision log:
`megamek/gateway/client/NOTES.md`, "Battlefield readout + player actions".

**Goal:** take the HTML5 client from "readable" to "fully playable". The run shows the battlefield state players asked
for, and adds the player actions the UI couldn't send yet.

**How:** the engine stays the only rules authority. Every new order is a packet the Java client already sends —
`moveEntity` with a `MovePath`, `sendAttackData` with the same `EntityAction`s, `sendModeChange`,
`sendAmmoChange`, `sendCalledShotChange` — built exactly as the Swing displays build it. The server validates every
one. Every preview number is the engine's own code: to-hit, MP, piloting rolls, arcs, aiming modes, charge and DFA
odds, damage, heat. No engine file changed.

## Protocol `mm-spectator/0.8`

The protocol was bumped once, at B1. Every addition is in both Java (`ViewModel.java`, `Commands.java`,
`CommandHandler.TYPES`, `Frames.PROTOCOL`) and TypeScript (`protocol.ts` types and descriptors). The Java wire-contract
test asserts every new field set, and the TS contract test parses the Java records. Both are green at every commit.

All additions are additive. New state fields are optional, and new unit fields are read as `?? []` (or checked for
null), so an older frame still renders; this is tested for each readout. The contract samples in `docs/` were
re-captured from live bot games with a new tool, `tools/capture-sample.mjs`. The final capture includes an ammo
explosion with all its critical events.

| | Added |
|---|---|
| `state` | `turns: TurnView[]`, `turnIndex`, `initiative: InitiativeView[]`, `events: EventView[]` (all optional) |
| `UnitView` | `locations: LocationView[]`, `heatCapacity`, `heatBuildup`, `crits: CritView[]`, `hullDown` |
| new commands | `setMode {unitId, weaponId, mode}`, `setAmmo {unitId, weaponId, ammoId}` |
| extended requests | `moveOptions.steps`; `planMove`/`move` `.steps`, `.attack` (`charge`/`dfa`), `.targetId`; `planAttack` `.twist`, `.flipArms`, `.aimAt`, `.called`; `fire` `.flipArms`, `.aimAt`, `.called`; `physical` attack `club` |
| extended replies | `movePlan` `.maxMp`, `.rolls`, `.attack` (`MoveAttack`); `moveEnvelope` `.canUnjam`, `.stances`; `attackPlan` `.secondaryFacing`, `.twists`, `.canFlipArms`, `.armsFlipped`, `.arc`, `.aimMode`, `.aimable`, `.aimAt`, `.calls`, `.called`; `WeaponOption` `.heat`, `.aimable`, `.modes`, `.mode`, `.ammo` (`AmmoChoice`), `.ammoId`, `.jammed` |

## Part 1 — battlefield readout

| | Before | After |
|---|---|---|
| **B1 Damage by location** | One armor bar and one structure bar per unit | A paper doll per 'Mek (left on the left, as in MegaMek's unit display; tripods and quads too; other units get a list). Each cell shows armor, rear armor and structure, coloured from green to red, with destroyed cells struck through. It appears for the selected unit and in a hover card over the board. |
| **B2 Initiative / turn order** | "Acting: X" in the header; the order was only in the log | A banner at the start of each turn phase: "Shadow Hawk (Starlight Racers) won initiative (8 vs 7) — Wolverine (Blackhearts) moves first". `init N ★` tags and turn-order chips in the Players panel. The strip adds "You move after X." / "2 of your units still to move this phase." **Individual initiative** (used by the Solaris bouts) is per unit, with the engine's crew modifiers. |
| **B3 Heat** | A heat number | A gauge against the heat scale (ticks at 14/19/30) reading "2 now + 21 this round − 20 sunk → about 3 next turn", plus the effects in force. The firing table gets a Heat column, and the projection follows the ticked weapons, warning before a shutdown or ammo-explosion roll. The scale is display text, as in the Java client's own heat panel. |
| **B4 Critical alerts** | Shutdown, prone and destroyed flags; everything else was buried in the log | New critical events of the live game pop up over the board, coloured by severity: crit, limb lost, ammo explosion, shutdown and restart, pilot hit, unconscious or killed, destroyed. Joining mid-game or replaying never floods old alerts. Lasting damage shows as chips ("Engine ×2", "LA Lower Arm", "RA +PPC ✕", "AC/5 jammed") and a `⚠N` badge in the unit list. |

## Part 2 — player actions

| | Before | After | Engine path |
|---|---|---|---|
| **A1 Step-by-step movement** | Click a hex for the path finder's whole route | W / S / R / Shift+R (or ↑ Step, ↓ Back, ↶, ↷) build the move hex by hex, showing "3 of 6 MP · 3 left" and any piloting roll. Backspace takes a step back, a click carries on from the stepped end, and Enter stops wherever you are. Click-to-hex remains the fast path. | `MovePath.addStep` per step, then `findPathTo` from the end; `clipToPossible` before sending, as `ready()` does |
| **A2 Torso twist / arm flip** | Not possible | A Torso row (↶ Twist, Ahead, Twist ↷, Flip arms) recomputes every weapon's to-hit and tints the forward arc on the board; the attack goes out with it. | Silent preview on the seat's copy; `TorsoTwistAction` / `FlipArmsAction`; `ComputeArc` for the arc |
| **A3 Aimed / called shots** | Not possible | Against an immobile target, or with a targeting computer in aimed mode, the target's paper doll appears: click a location to aim. With the TacOps option, High / Low / Left / Right calls are offered (+3). | The aiming mode and allowed locations mirror `AimedShotHandler`; `setAimedLocation` / `setAimingMode`; `sendCalledShotChange` |
| **A4 Unjam + modes + ammo** | Not possible | An **Unjam** button when an autocannon is jammed; mode and ammo menus per weapon (rotary AC rate of fire, slug / cluster). The numbers and heat follow each change. | The `unjam_rac` movement step; `setMode` / `loadWeapon` on the copy, then `sendModeChange` / `sendAmmoChange` |
| **A5 Physical variety** | Punch, kick, push | **Charge** and **DFA** in the movement phase show the engine's odds and damage dealt and taken; a **club** option in the physical phase. Push is kept. | The CHARGE / DFA step with the target on it, as `MovementDisplay` builds it; `ClubAttackAction` |
| **A6 Stance** | Standing up only as part of a path | **Go prone**, **Stand up**, **Careful stand** and **Hull down** are offered as the rules allow where the path ends, with their MP and piloting roll. | Engine movement steps; `updateProneButtons` mirrored |

Every action goes through the clarity-pass seam:
- a `controls.ts` registry line, so the help panel and the README player guide update (both are tested);
- a `PlanStep` and its sentence where the action has one: stepped, stepped-illegal, melee-target, melee-planned and melee-illegal. The guidance sweep covers them, and its turn-order line too;
- a Done meaning in `actions.ts`;
- a UI control;
- a **live test** in `PlayActionsLiveTest`, which plays real seats against the real server on four new test scenarios.

## Fidelity gaps found and fixed (gateway translation, not rules)
- `move` didn't clip the path to its legal part before sending, as the Java client does (A1).
- `punch-both` sent a LEFT and a RIGHT punch; the Java client sends one BOTH action, which the server splits (A5).
- `planAttack` ignored a twist when previewing; it now previews twists and flips (A2).
- Mode, ammo and called-shot changes aren't echoed by the server, so they are applied to the seat's copy first, as the
  Java client does (A3, A4).

## Cross-play

Nothing in the path a Java or Swing seat uses changed. `./gradlew :megamek:gatewayTest`, including `CrossPlayTest`
(a browser seat against a Java client to victory), is green at every commit: 66 tests → 86, 0 failures. The
`CrossPlayTest` flake noted in the UX report (a round-1 kill before 6 browser orders) did not occur in this run, so
its threshold was left as is. By hand, several turns against Princess in its own JVM (`runJavaSeat`) used B1–B4,
A1 (W W R Enter → engine moved to 1512 facing SW), A2 (flip arms → arm weapons "Impossible"; twisted fire applied by
the engine) and A4 (rotary AC to 6-shot, heat 1 → 6).

## Bundle

| | before (`feature/web-client-ux`) | after | delta |
|---|---|---|---|
| JS | 112.81 kB (38.20 kB gzip) | 138.55 kB (46.29 kB gzip) | **+25.7 kB raw / +8.1 kB gzip** |
| CSS | 15.64 kB (4.13 kB gzip) | 21.24 kB (5.34 kB gzip) | +5.6 kB / +1.2 kB gzip |

By milestone (JS raw, kB): B1 +2.4, B2 +3.3, B3 +2.6, B4 +2.7, A1 +3.5, A2 +2.1, A3 +2.1, A4 +2.3, A5 +3.8,
A6 +1.0. There are no new runtime dependencies, and the client is still framework-free.

## Tests
- Client: 174 → **224** tests across 24 files. New: locations, turns, heat, alerts, and many controller flows (stepping,
  twist/flip, aim/call, modes/ammo, unjam, charge/DFA, stance).
- Java: `ViewModelBuilderTest` (locations, turns, initiative incl. individual, heat, crits, events, wire field sets),
  `EventExtractorTest`, `SeatCommandTest` (weapon heat live), and **`PlayActionsLiveTest`** with 10 live tests for A1–A6.

## Remaining backlog
- **Searchlight**, **artillery / indirect fire / TAG**: the targeting phase is still a "pass" phase in the web client.
- **Aerospace and VTOL movement**: `moveOptions` answers `unsupported` for aero.
- **Minefields**: laying, clearing, and minefield deployment.
- **Multi-target secondary modifiers**: the Java client calls `game.addAction` for each declared attack, so later
  to-hit numbers include the secondary-target modifier. The web preview doesn't (the server's resolution does), and
  front-arc attacks aren't reordered first.
- **Client-feedback dialogs**: AMS assignment, domino effect, hidden-unit point-blank shots and TAG/teleguided target
  choice are still answered by the seat with the engine's defaults.
- Vehicle weapon-malfunction repair and turret unjam (firing-phase actions).
- A club's aimed blow (high/low table), zweihander swings, a choice among several clubs, and offering "punch both" as
  an option.
- Lateral-shift buttons: the path finder already uses shifts where allowed.
- MASC / supercharger, sprint and evade.
- QuadVee and LAM conversion.
- The TacOps extended heat scale.
- A weapon's pending (next-round) mode.
- Aimed-shot side masks for large-support and super-heavy vehicles: all their sides are offered here.
- **Wire additions the UX report listed that this run didn't need:** the round a unit arrives (#2), why an order was
  refused (#3), the game's round limit (#4), the seat grace period in `hello` (#5), a per-phase damage summary (#6,
  partly covered by B4's events), and whether conceding is possible (#7). Turn order (#1) is done in B2.
- Dev-loop note: a gateway JVM left running while the gateway classes are rebuilt can throw `NoSuchMethodError` on a
  changed record, which is an `Error` the request handler doesn't catch, so the browser times out. Restart it after
  rebuilding.
