# MegaMek web client — minefields + secondary-target to-hit (M1, M2)

Branch `feature/web-client-mines`, cut from `feature/web-client-play` (0d8b2d7834). Three commits: M1, M2, then this
report. Not pushed. Milestone reports: `WEBCLIENT-MINES-M1-REPORT.md`, `WEBCLIENT-MINES-M2-REPORT.md`. Decision log:
`megamek/gateway/client/NOTES.md`, "Minefields + secondary-target to-hit".

**Same discipline as the play run.** The engine is the only rules authority. Every order is a packet the Java client
already sends, built as its display builds it, and every preview number is the engine's own code. No engine file
changed. There is one deliberate exception, which follows from a finding: the server takes laid minefields as sent,
so before sending, the gateway applies the Java minefield display's own limits (see M2).

## Protocol `mm-spectator/0.8` → `0.9`
Bumped once, in M1. All additions are additive and made in lockstep in Java (`ViewModel.java`, `Commands.java`,
`CommandHandler.TYPES`, `Frames.PROTOCOL`) and TypeScript (`protocol.ts`). The Java↔TS contract test is green at
both commits. One refinement: request records are now the NON_NULL records *with a `type`*, because
`DeclaredFire` and `LaidMine` are nested inside requests rather than being requests themselves.

| | Added |
|---|---|
| `state` | `minefields: MinefieldView[]` (`pos`, `type`, `density`, `ownerId`, `setting`); optional, absent when none |
| `events[].kind` | `mine`, `mine-cleared`, `mine-accident`, `mine-found` |
| new commands | `mineOptions` → `mineAllotment`; `layMines {minefields: LaidMine[]}` |
| extended requests | `planAttack.declared`, `fire.declared` (`DeclaredFire[]`); `move.clearMinefield` |
| extended replies | `attackPlan.targets` (`TargetRole[]`: `targetId`, `primary`, `modifier`, `reason`); `moveEnvelope.clearable` (`MineClearing[]`) |

Older frames still render: there's no `minefields` (read as `?? []`, tested), and a 0.8 attack plan without
`targets` doesn't offer split fire, because a 0.8 gateway would refuse `declared` (tested).

## M1 — secondary-target to-hit
| | Before | After |
|---|---|---|
| Targets per unit per turn | One (`fire` sent everything at one target and ended the turn) | Several. `T` / **+ Target** holds the ticked weapons; another enemy is clicked; one declaration sends them all |
| Second target's preview | No modifier (the server added it when resolving) | The engine's +1 (the rules module's value), with "secondary target modifier" in the reason |
| Primary target | Not modelled | The engine's choice, shown as "· primary target" / "· secondary target +1". A target ahead beats one to the side even when declared second |
| Send order | — | Forward-arc targets first, as `FiringDisplay.ready` |

How it works:
- `planAttack` adds the held attacks to the seat's game with `game.addAction`, in send order, and marks their weapons
  fired, as `FiringDisplay.fire` does. Then it computes to-hit and takes them out again.
- `attackPlan.targets` comes from `Compute.getSecondaryTargetMod`.
- The contract change was needed: there were no "already declared attacks" to count, because the client couldn't
  declare a second target at all.

Live check (`SplitFireLiveTest`): every number at a second target ahead is the first-target number +1, and **the
server resolved every shot at exactly the previewed number**. This holds both for a front + front split and for a
side-then-front split, where the primary flips to the target ahead. Found on the way: this fork's core rules module
uses +1 outside the forward arc too (Total Warfare uses +2), so the test reads the value from the rules manager.

## M2 — minefields
| | Before | After |
|---|---|---|
| See | Nothing on the board | Badges per minefield (owner colour, type letter, density) and hover text. Visibility is the engine's: each seat sees what the server told its player; the spectator feed sees all |
| Effects | Log lines only | `mine` / `mine-cleared` / `mine-accident` / `mine-found` alerts through B4's event channel |
| Lay | `deploy_minefields` wasn't even a turn phase in the client | Type buttons with counts, density, vibrabomb setting, click to place, **Lay** / **Lay none**. It sends exactly what the Java display's Done sends |
| Clear | Not possible | Infantry in a mined hex: **Clear … minefield** shows the engine's odds, then sends the `CLEAR_MINEFIELD` step |

Findings:
- **The server doesn't validate laid minefields.** `receiveDeployMinefields` trusts the packet, so the gateway applies
  `DeployMinefieldDisplay`'s limits before sending: allotment, one minefield of a type per hex, water rules, density,
  vibrabomb setting. Anything a Java display wouldn't send is refused. Six refusals are live-tested.
- **Scenarios couldn't seed mines.** MMS v2 has a `TODO minefields`, and the S7 contract has no field for them. The
  gateway now reads an optional `minefields:` block (`toLay` and `laid` per faction) in the scenarios it seeds. The
  engine's loader ignores the block.

Live check (`MinefieldLiveTest`, on the seeded `GatewayTestMinefield.mms`): each side sees only its own minefields
and the spectator sees all; laying is validated as above, placed by the server and kept hidden from the opponent.
With a d6-only test RNG:
- a 'Mek walks into a minefield, gets a `mine` alert, and the minefield is revealed to its side;
- infantry clears its minefield, gets a `mine-cleared` alert, and the minefield is gone.

By hand in two in-app browser tabs, the whole minefield phase and the platoon's clear were played on the dev gateway.
That surfaced three UI fixes (the actor picker and turn-order line in the mine phase, round "-1", badge size and
layer order).

## Cross-play
Nothing in the path a Java or Swing seat uses changed. The gateway only adds requests, and `fire` with no `declared`
sends the same packets as before. `./gradlew :megamek:gatewayTest`, including `CrossPlayTest` (a browser seat
against a Java client to victory), was green at each commit: **86 → 88 (M1) → 92 tests (M2), 0 failures**.

A pre-existing flake was found and fixed on the way: the A6 stand-up live test assumed a failed stand ends the
unit's turn, but the engine hands the turn back for another try. It failed in about a third of full runs; the test
now accepts the 2 MP charged. That was a test assumption only.

## Bundle
| | before (`feature/web-client-play`) | after | delta |
|---|---|---|---|
| JS | 138.55 kB (46.29 kB gzip) | 154.27 kB (50.87 kB gzip) | **+15.7 kB raw / +4.6 kB gzip** (M1 +4.6, M2 +11.2 raw) |
| CSS | 21.24 kB (5.34 kB gzip) | 21.54 kB (5.38 kB gzip) | +0.3 kB |

No new runtime dependencies; still framework-free.

## Tests
- Client: 224 → **242** tests across 25 files (`npm test && npm run build` green).
- Java: 86 → **92** (`gatewayTest`, 0 failures). New: `SplitFireLiveTest` (2), `MinefieldLiveTest` (2),
  minefield cases in `ViewModelBuilderTest` and `EventExtractorTest`. New scenarios: `GatewayTestSplitFire.mms`,
  `GatewayTestMinefield.mms`.

## Intentionally descoped (not implemented)
**Searchlight, artillery / indirect fire / TAG, and aerospace / VTOL movement remain unimplemented on purpose.**
Arena play doesn't need them. The targeting phase is still a "pass" phase in the web client, and `moveOptions` still
answers `unsupported` for aero.

## Remaining backlog (new)
- Arena bouts seeding mines: the manager would write the `minefields:` block (or a future `s7.scenario-input` field).
  That is cross-repo contract work.
- Laying EMP, tripwire and pitfall minefields. They are shown, not laid. The Java display's tripwire/pitfall placement
  check reads as inverted (`if (hex.canPlaceMinefield(...)) → error`), so it wasn't mirrored.
- Command-detonated minefields: they can be laid and seen, but there's no "detonate" order yet.
- Clearing minefields by weapon fire (TacOps), and minesweepers: the engine resolves these, the client has no order
  for them.
- Mine-dispensing ammunition (thunder munitions), and vibrabomb settings on attacks.
- From the play run's list, still open: client-feedback dialogs, club variants, MASC/sprint/evade, QuadVee/LAM,
  the TacOps heat scale, and the UX wire additions #2–#7.
