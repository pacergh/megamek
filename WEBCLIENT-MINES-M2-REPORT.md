# Web client M2 — minefields

Branch `feature/web-client-mines`, protocol `mm-spectator/0.9` (bumped in M1; M2 adds to it).

## What was added
| | Before | After |
|---|---|---|
| **See them** | Minefields weren't in the view model; the board never showed them | `state.minefields` (`pos`, `type`, `density`, `ownerId`, `setting`). Badges in the owner's colour show the type letter, plus the density when zoomed in. The hex info line describes them on hover. Each seat sees only the minefields the engine told its player about (its team's, plus enemy ones once found or set off). The spectator feed sees all of them. |
| **Effects** | A minefield hit was only a line in the log | Engine reports become events: `mine` (hit, inferno, vibrabomb, EMP, tripwire, pitfall), `mine-cleared`, `mine-accident` and `mine-found`. They pop up as B4 alerts. |
| **Lay** | `deploy_minefields` wasn't a turn phase in the client; a seat was told "Done when you have read it", and the server's turn ignores that | A mine-laying mode. Type buttons show counts, plus a density menu and a vibrabomb setting. Click hexes to place mines, then **Lay** / Enter / Done; **Lay none** skips. Built from `mineOptions` → `mineAllotment`, and `layMines`, which sends exactly the packets the Java display's Done sends. |
| **Clear** | Not possible | Infantry in a mined hex gets **Clear … minefield**. The panel shows the engine's odds (cleared on 10+, set off on 5 or less), then Enter sends the `CLEAR_MINEFIELD` step, as the Java Clear button does. |

Each item goes through the clarity-pass seam:
- registry lines: `mine-type`, `mine-place`, `mine-confirm`, `clear-mine` and `mines`;
- plan steps `mine-pick`, `mines-placed` and `clear-mine`, each with its sentence;
- Done meanings ("lay N", "clear");
- the controls;
- live tests.

## Protocol delta (0.9, additive)
| | Added |
|---|---|
| `state` | `minefields: MinefieldView[]` (optional; absent when none) |
| `events[].kind` | `mine`, `mine-cleared`, `mine-accident`, `mine-found` |
| new commands | `mineOptions` → `mineAllotment {mines: MineCount[], densities, minSetting, maxSetting}`; `layMines {minefields: LaidMine[]}` (`at`, `type`, `density?`, `setting?`, `depth?`) |
| extended | `moveEnvelope.clearable: MineClearing[]` (`type`, `density`, `clearOn`, `accidentOn`); `move.clearMinefield` |

An older frame without `minefields` still renders (tested); the client reads it as `?? []`.

## Findings
- **The server doesn't validate laid minefields.** `TWGameManager.receiveDeployMinefields` adds whatever the packet
  holds. The limits live in the Java client's `DeployMinefieldDisplay`. So the gateway applies that display's own
  limits before sending, and refuses the whole order with `bad-request` otherwise:
  - the allotment;
  - one minefield of each type per hex;
  - only conventional and inferno mines in water;
  - a density the dialog offers;
  - a vibrabomb setting of 10–200 t.

  This is the one place the gateway checks rather than forwards. A browser can't send what a Java client's display
  wouldn't. The brief assumed the server would do this; it doesn't.
- **Scenarios can't seed mines yet.** MMS v2 has `TODO minefields`; only v1 scenarios give factions allotments. The S7
  scenario contract has no field for them either. So the gateway reads an optional top-level `minefields:` block
  (`toLay` and `laid` per faction) in the scenarios it seeds (`ScenarioMinefields`); the engine's loader ignores it.
  The test scenario `GatewayTestMinefield.mms` uses it. The manager can write the same block once arena bouts need
  mines.
- Found live, by hand on the dev gateway, and fixed:
  - in the mine phase the Orders panel said "None of your units can act right now" and the strip said "Your last unit
    to lay minefields";
  - the header showed round "-1" before the first initiative;
  - minefield badges were specks at the fit zoom and could hide under unit tokens.

## Tests
- Client: 228 → **242** tests across 25 files. Covered:
  - the minefield phase in `ordersFor`;
  - guidance for every new step, and no unit count in the mine phase;
  - the Done meanings;
  - the controller's laying flow: allotment, placing and taking back, density, vibrabomb setting, Esc, Lay, Lay none;
  - the clearing flow: offered, odds shown, Esc, Enter sends;
  - the mine layer, including an older frame;
  - the contract records.
- Java:
  - `ViewModelBuilderTest`: minefields by hex, type, density, owner and setting; absent when none; the wire field set.
  - `EventExtractorTest`: the minefield report ids.
  - **`MinefieldLiveTest`** (2 live tests). Each side sees only its own seeded minefield, and the spectator sees both.
    Six invalid orders are refused and nothing is sent. A valid order is placed by the server and spends the
    allotment; Red sees the new minefields, Blue doesn't. With every d6 forced to six by a test RNG:
    - the platoon is offered its minefield;
    - the Rifleman steps into Blue's minefield, which gives a `mine` event and reveals it to Red;
    - the clear resolves after firing, giving `mine-cleared`, and the minefield is gone.
- By hand, in two in-app browser tabs on the dev gateway with the seeded scenario:
  - Red placed a conventional and a vibrabomb minefield and laid them;
  - Blue's frame never listed them;
  - Blue's turn in the mine phase showed "no minefields left — Lay none";
  - the platoon's Clear showed the engine's odds, and the server took the order (platoon done, still in its hex).

## Pre-existing flake fixed
`PlayActionsLiveTest.goingProneAndStandingUp…` (A6) failed in about a third of full runs. A diagnostic showed the
stand-up was played (2 MP charged) but the piloting roll failed. The unit stayed prone and the engine gave it the turn
again to try once more, so the test's "the unit is done" never came true. The test now accepts the charged MP too.
This was a test assumption, not a gateway change. After the fix: the class 4/4 runs green, the full suite 92/92.

## Bundle
JS 143.12 → 154.27 kB (47.61 → 50.87 kB gzip; +11.2 kB raw). CSS unchanged at 21.54 kB. No new dependencies.
