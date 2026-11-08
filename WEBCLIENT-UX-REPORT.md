# MegaMek web client — UX clarity pass (U1–U5)

Branch `feature/web-client-ux`, cut from `feature/quickstart` (44b71cb8d7). Six commits: one per milestone, then this
report. Not pushed. Per-milestone reports: `WEBCLIENT-UX-U1-REPORT.md` … `-U5-REPORT.md`. Decision log:
`megamek/gateway/client/NOTES.md`, "UX clarity pass".

**Goal:** a first-time player always knows what to do, above all at deployment. The controls already existed
(C1–C6); they were only written down in the README and NOTES. Now the interface teaches them.

**Constraints held:** presentation only. `git diff feature/quickstart` touches nothing under `megamek/src`,
`megamek/gateway/src`, the gateway's tests or resources, or `client/src/protocol.ts`. No new command, request, field
or player action; all guidance comes from state the client already had. No framework (vanilla TS + DOM). Cross-play
is unaffected: the browser sends exactly the commands it sent before, through the same code paths. `gatewayTest`
(66 tests, including `CrossPlayTest`) is green at every commit. One intermediate U5 run hit a known kind of flake:
`CrossPlayTest` needs the scripted browser seat to send 6 orders before the game ends, and the Java client's Marauder
won by combat in round 1, after 3. It passed in 3 runs alone and in a full re-run. The test doesn't load the web
client, and no Java changed. Worth loosening that threshold (or seeding the dice) upstream of this branch.

## What changed, per milestone

| | What | Where |
|---|---|---|
| **U1** | A **"what to do now" strip** under the header, always visible: a chip (Your turn · Press Done · Waiting · Watching · Replay · Game over · Offline) and one instruction with key caps, for every phase, step, role and connection state. Your turn is unmistakable: yellow strip, yellow frame round the board, one flash at the start of the turn, ▶ in the tab title. No audio. | `src/guide/guidance.ts` (all copy, pure), `markup.ts`, `strip.ts` |
| **U2** | **? Help** (or `?` / `H`): every mouse and keyboard control, grouped by phase, each phase with one line on what it is for. Opens at the current phase, non-modal so you can try a key while reading, full screen on a phone. Rendered from **one controls registry**, which now also binds the keyboard. | `src/guide/controls.ts`, `helpPanel.ts` |
| **U3** | Labelled actions in the strip: **Undo** (= Esc), **Done** (= Enter) saying what it will do ("Done · move", "Done · fire 3", "Done · next"), **Leave game** (the launcher's `?return=` link, else the seat's own Leave), **? Help**. Unavailable actions are greyed with a tooltip saying why. | `src/guide/actions.ts` (pure), `main.ts` |
| **U4** | A **one-time intro tour**: numbered rings round the strip, the board, the orders area and Help, plus one card explaining them. "Don't show this again" is ticked by default, the choice is kept in `localStorage` (blocked storage is safe), `?tour=0` turns it off, and the help panel can show it again. | `src/guide/coachMarks.ts` |
| **U5** | Focus order, focus rings, ARIA roles and live region, `aria-keyshortcuts`, contrast measured (≥ 5.1:1), high-contrast and reduced-motion support, a phone-width overflow fix, and a **Player guide** in `megamek/gateway/README.md` that mirrors the in-app help. | `style.css`, `README.md` |

### Fixes found along the way (all client-side)
- **Enter with only a hover preview** (no hex clicked) sent a move with no destination, i.e. *stand still*. Enter
  now needs a clicked destination, as the Move button always did.
- **Walk-on units:** Enter now enters at the chosen hex and stops (what the existing **Enter only** button sends),
  so "press R to turn it, Enter to confirm" is true there too. Enter/Done also passes in phases without web orders.
- Clicking a hex other than the previewed one briefly kept the preview's path as the plan.
- **Focus traps around Enter:** closing help left focus on the ? button (the next Enter reopened help), and a
  mouse-focused header button (zoom, Live) was also clicked by a game Enter. Now focus returns to whatever opened the
  panel, strip buttons don't take focus on mouse clicks, clicking the board releases focus, and Enter/Space go to a
  button only when it was reached by keyboard.
- Deployment hexes, the thing the player is told to click, are tinted more strongly and outlined.
- The header's playback bar forced ~430 px on a 375 px phone; it now wraps.

## Deployment, before and after

**Before:** in a Solaris bout the board appeared and the header said "movement". The only instruction was in the
side panel — "Wolverine WVR-6R enters the map this turn: click a highlighted deployment hex." — and the faintly
highlighted hexes were easy to miss. After the click, Enter did nothing until a destination was planned. R, Enter and
Esc were documented only in the README.

**After:**
1. The tour (first visit) points at the strip, the board, Orders and Help.
2. The strip, in yellow: **"Your turn — Place your 'Mech — click a highlighted hex in your deployment zone, press
   `R` to turn it, `Enter` to confirm."** The deployment row is tinted blue and outlined. **Done** is greyed:
   "Click a highlighted hex to bring Wolverine WVR-6R on first."
3. After the click: "Turn Wolverine WVR-6R with `R` / `Shift+R`, then `Enter` or **Done** to enter there and stop —
   or click a coloured hex to move on in. `Esc` picks another hex." Undo and **Done · enter** light up.
4. Enter → the engine places the 'Mech; the strip moves on to "Waiting for Starlight Racers: Dex Orlov (bot) to
   move…", and later "Fire with Wolverine WVR-6R — click an enemy to see your to-hit numbers."

Found live: the Solaris bouts (MMS `deploy: N/S`, no positions) have no deployment *phase*. Under the core rules,
units walk on during the first movement turn. Both paths now get the same instruction.

Verified live in each milestone: gateway on the Solaris sample bout, this browser as Blackhearts, Princess
(`runJavaSeat`, a separate JVM) as Starlight. Done → walk-on → R → Enter (engine placed the Wolverine at 0801) →
firing through the strip's **Done · fire 1** (engine: AC/5 at 11+, miss) → report. Also tested: a spectator tab,
375×812, the tour, the help panel, focus behaviour. No console errors.

## Bundle size

| | before (`feature/quickstart`) | after | delta |
|---|---|---|---|
| JS | 85.12 kB (29.45 kB gzip) | 112.81 kB (38.20 kB gzip) | **+27.7 kB raw / +8.75 kB gzip** |
| CSS | 9.88 kB (2.84 kB gzip) | 15.64 kB (4.13 kB gzip) | +5.8 kB / +1.3 kB gzip |

By milestone (JS raw): U1 +9.3, U2 +10.6, U3 +4.3, U4 +3.4, U5 +0.2. About 10 kB of it is player-facing copy (the
guidance strings and the help registry). There is no new runtime dependency. `happy-dom` is a dev dependency used
only by the DOM tests. If size ever matters more than simplicity, the help prose could be lazy-loaded (the key
bindings would stay in the main chunk); it isn't worth the split today.

## How the guidance stays in sync with real state

- **No state of its own.** The strip is `guidanceFor(input)`, a pure function of the connection status, the **live**
  state frame (phase, acting player, done flags, victory), the seat, the order mode from `orders.ts` (the same
  function that drives the Orders panel) and the controller's planning step (which unit, hex or target the player
  has picked: client state, not rules). It is re-evaluated on every rendered frame, after every controller render
  (`host.changed()`, so async plan replies update it), and on connection, seat and concede events. No timers, no
  guesses. A replayed frame adds a "Replay" note but never changes the turn guidance.
- **Done is Enter and Undo is Esc.** The buttons call `play.confirm()` / `play.cancel()`, and their enabling rules
  mirror those methods. `test/controller.test.ts` drives the real `PlayController` through deployment, movement,
  walk-on, firing and report/pass phases, checking at each step that Done is enabled exactly when Enter sends an
  order.
- **Help cannot drift from the keys.** One registry renders the help and binds the keyboard. The handler table is
  typed from the registry's keyed entries, so a key without a help line (or the reverse) does not compile.
  `test/controls.test.ts` pins every key the client had before; `test/playerGuide.test.ts` fails if the README's
  Player guide loses a section, a key or a phase sentence.
- **Copy completeness:** `test/guidance.test.ts` sweeps every phase × mode × step × role (>1,000 combinations) for a
  non-empty message with no unfilled `{placeholder}`.

Tests: client 123 → **174** (51 new: guidance 16, controls 7, help panel 6, actions 7, controller 5, coach marks 6,
player guide 4). `npm test && npm run build` and `./gradlew :megamek:gatewayTest` are green at every commit.

## State I wanted but the view model doesn't expose (did without; no contract change)

1. **Turn order / initiative result.** Only `activePlayerId` is sent, so the strip can't say "you move after
   Princess" or "2 of your units still to move this phase". Initiative lives only in the log text.
2. **When a unit arrives.** `UnitView.deployed` exists, but not the unit's deployment round, so the client can't say
   "your Wolverine arrives in round 3".
3. **Why an order was refused.** The server re-sends the turn and the client infers a refusal after 4 s. A reason
   would let the strip say *why*.
4. **The game's round limit** (`--rounds 30`, a draw after it): the strip could say "Round 3 of 30".
5. **The seat grace period** (`--seat-grace`, default 120 s): not in `hello`, so the copy says "a couple of minutes".
6. **A per-phase summary for you** ("your Wolverine took 12 damage"). Today it is only in the log; the client could
   diff states, which wasn't done in this pass.
7. **Whether conceding is possible** (`no-opponent`): only known by trying.

Each is a small, additive wire change for a future protocol bump; none was needed to make the client teachable.

## Next steps

1. **Surface more player actions** (the separate run): eject, unjam, torso twist, flip arms, searchlight, charge/DFA,
   clubs, go prone / stand up / hull down, sprint/MASC, artillery in the targeting phase (today a "pass" phase),
   aerospace movement. The seam is in place. For each: a `Commands.java` entry, a registry line in
   `guide/controls.ts` (keys + help text, enforced by the compiler), a `PlanStep` and its sentence in
   `GUIDE_TEXT.turn` (the sweep test fails on gaps), and its Done meaning in `guide/actions.ts`.
2. **Keyboard hex cursor**, so the board itself is usable without a mouse (the one remaining a11y gap); the unit list
   rows are also mouse-only (pre-existing).
3. **Touch:** long-press to turn, bigger hit targets, a bottom action bar on phones.
4. The wire additions above (turn order, deployment round, refusal reasons, round limit, seat grace).
5. A light theme, if wanted; the client is dark-only today.
6. Optional, opt-in sound for "your turn" (left out on purpose: off by default was the brief).
