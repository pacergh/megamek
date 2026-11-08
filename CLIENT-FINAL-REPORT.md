# HTML5 Web Client — Final Report (2026-11-08)

Branch **`feature/web-client`**, cut from `feature/spectator-client`. Local commits only: nothing pushed, no PRs, `main`
untouched. Per-milestone reports: `CLIENT-MILESTONE-C1-REPORT.md` … `C6`. Decision log:
`megamek/gateway/client/NOTES.md`. Run docs: `megamek/gateway/README.md`.

**Bottom line:** the read-only spectator is now a playable HTML5 client. A browser can take a player's seat on a
MegaMek dedicated server, see only what that player may see, and play movement, firing, physical attacks and
deployment against another browser or a **Java client on the same server**. I ran full games to victory in
automated tests and played rounds by hand in the in-app browser. The engine stays the only rules authority. Each seat
is an ordinary engine `Client` inside the gateway: the server filters what it sees and validates every order it
sends. On the way I found and fixed four engine concurrency bugs.

## State of each milestone

| | Milestone | State | Commit |
|---|---|---|---|
| C1 | Wire upgrades + spectator richness (`mm-spectator/0.2`) | **Done.** Separate `board` frame (state frames ~23 KB → ~7 KB), terrain exits (roads/bridges/cliffs as in the Java client), structured attacks from the engine's reports → fire lines and hit flashes, victory info, all boards | `a1f7749bd8` |
| C2 | Per-player filtered views (`0.3`) | **Done.** Seat = engine client over loopback, so the server's own double-blind/hidden-unit/report filtering applies; spectator vs seated roles, join/resume/leave, seat key, `--no-spectators`. Test proves a seat hides what it should | `db47ad41a2` |
| C3 | Command path (`0.4`) | **Done.** Typed contract (`Commands.java` ↔ `protocol.ts`, contract-tested); queries run the engine's client-side path finder and to-hit code; commands become the Java client's packets; illegal commands are refused or clipped **by the server** (tested) | `6d7a51261c` |
| C4 | Interactive UI (`0.5`) | **Done.** Orders panel + board: envelope, hover/click path planning with facing, walk-on deployment, firing table, physical attacks, deployment, pass, Done; "your turn" state; engine-rejection notice | `3c5b63d9f6` |
| C5 | Cross-play | **Done.** Full games to victory, browser seat vs Java client by name (automated); live with a Java client in its own JVM; the real Swing client takes a seat next to a browser seat | `f5a2142ea6` |
| C6 | Robustness, engine fixes, polish | **Done**, except unit art (see below). Engine: `disconnected` and the "immediate" packets under `serverLock`, the packet pump's lost wake-up, the autosave infinite loop. Reconnect/resume, replay scrubber, measured performance, caching headers | `1c425f6378` |

## How to run

From the fork root, with `../mm-data` next to it.

Two humans in browsers. Open <http://localhost:8080/?seat=Red%20Team> and <http://localhost:8080/?seat=Blue%20Team>:
```bash
./gradlew :megamek:runGateway -PgatewayBuildClient -PgatewayArgs="--scenario gateway/scenarios/GatewayTestCloseDuel.mms -port 2346"
```
A browser against a Java seat. Either a human in the Swing client:
```bash
./gradlew :megamek:run --args='-client -server 127.0.0.1 -port 2346 -player_name "Blue Team"'
```
or Princess in its own JVM:
```bash
./gradlew :megamek:runJavaSeat -PjavaSeatArgs="--port 2346 --name Blue_Team"
```
Spectating a looping bot game:
```bash
./gradlew :megamek:runGateway -PgatewayBuildClient -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```
In the client: click a highlighted hex to plan a move, click it again or press R / Shift+R to turn, and Enter to send.
Click an enemy to see to-hit numbers. Done ends report phases, Esc drops a plan. The header slider (or ← / →, L for
live) scrubs back through the game. A reload resumes your seat. `?debug` exposes `window.mmDebug` for scripted checks.

## How to test (all green at the final commit)

Gateway: 31 tests, including live-server tests for seats, double-blind filtering, commands, physical attacks,
walk-on deployment, and a cross-play full game.
```bash
./gradlew :megamek:gatewayTest
```
Client: 115 tests (11 files). The build also type-checks and runs the wire-contract tests against the Java sources.
```bash
cd megamek/gateway/client && npm test && npm run build
```
Engine regression for the touched server files: 127 classes, 1,055 tests, 0 failures.
```bash
./gradlew :megamek:test --tests 'megamek.server.*' --tests 'megamek.utilities.ScenarioGameRunnerTest'
```

- The contract test fails the client build on any Java↔TS drift in `ViewModel.java`, `Commands.java`, `Frames.java`
  or the Java wire-contract test. I re-verified this by mutating records in C1 and C3.
- Bundle: 82 KB JS (28 KB gzipped), no framework.

## What's stubbed, and why

| Item | Why |
|---|---|
| **Unit icons** (glyph tokens instead) | `LICENSE.assets` is CC-BY-NC-SA-4.0 (the top-level LICENSE prose also says CC-BY-NC-4.0), the non-commercial clause depends on how the platform runs, and the art has no per-file credits. Not clearly cleared, so not bundled (guardrail). **Needs your decision.** |
| Torso twist, aimed/called shots, ammo and weapon-mode switching, charges/DFA/clubs, artillery, spotting/TAG, minefields, aerospace movement and envelopes | Not in the UI or contract yet. The gateway translates only what the UI sends. The server still resolves these correctly when other clients use them. |
| Deployment elevation choices (bridges, buildings, water), trains/towing | Walk-on placement uses elevation 0; the server validates placement. |
| Client feedback requests (AMS target, domino step, hidden point-blank shots, TAG) | Answered by the seat with the engine's own defaults (the auto-AMS pick bots use), so a browser never stalls the game. Not yet surfaced to the player. |
| To-hit preview with several targets | `planAttack` doesn't include the secondary-target modifiers from other attacks declared in the same turn. The server's resolution does. |
| Lobby / game setup / unit selection | Games come from scenarios (or a Java client's lobby). The browser can only take seats. |
| Accounts / authorization | Anyone who can reach the gateway may take a ghost seat (optionally gated by `--seat-key`). This is MegaMek's own trust model on its TCP port. |
| Multi-board rendering live | Implemented and unit-tested; not seen live (no multi-board scenario here). |
| Docker image | Still untested (no container runtime on this Mac; unchanged from the spike). |

## Exact remaining work for a production player client

1. **Identity and seats.** Real accounts mapped to seats, with authorization on `join`/`resume`. Per-game gateways
   behind a match service (one `mm-server` per match, as in the v0.3 analysis). Seat tokens persisted beyond one
   gateway process.
2. **Lobby.** Create/join games, choose units (MUL/army builder), map/options, ready-up. This needs a lobby contract
   (`PLAYER_UPDATE`, `sendAddEntity`, map settings) translated the same way as C3.
3. **Rules coverage in the UI.** For each, add a contract record, translate it to the Java client's existing call, add
   a UI control and a live test:
   - Torso twist and arm flip
   - Aimed and called shots
   - Ammo and mode switching
   - Charge, DFA, club and push variants
   - Artillery and indirect fire, spotting, TAG
   - Minefields
   - Searchlights
   - Ejection and abandonment
   - Unjam
   - Aerospace and VTOL movement (envelope via `newInstanceOfOneToAllAero`)
   - Infantry/BA specials
   - Multi-target firing with secondary modifiers (add declared attacks to the seat game before `planAttack`, as
     `FiringDisplay` does)
4. **Client feedback requests surfaced** as browser dialogs with a timeout falling back to today's engine default.
5. **Fog-of-war presentation** for double-blind: sensor contacts and "last seen" markers from the filtered view, and
   per-player report obscuring in the log (already filtered by the server; needs styling).
6. **Unit art** once licensing is settled. Serve from the operator's mm-data at runtime, with attribution, rather than
   bundling.
7. **Mobile/touch:** long-press for facing, a larger hit area, a bottom-sheet Orders panel. It works at phone width
   today but was not designed for touch play.
8. **Operations:**
   - Docker image test and compose (blocked here)
   - Upstream the four engine fixes
   - Metrics and logging for seats
   - A load test with many spectators
   - Optional `seq`-based unit deltas if large games make 7 KB frames matter
9. **Delayed spectator feed (anti-ghosting).** Delay `--no-spectators` output instead of disabling it, for hosted
   hidden-information games.

## Things that need you

- **Unit art licensing** (see table): is the platform strictly non-commercial, and how should CC-BY-NC-SA attribution
  appear? Or ask the MegaMek team.
- **The four engine fixes** in `megamek/src/megamek/server/`. They are small and independent; consider proposing them
  upstream.
- Optional: try a game against the Swing client yourself with the commands above. Everything else in cross-play was
  automated or driven from the in-app browser.

## Commits on `feature/web-client`

| Commit | |
|---|---|
| `a1f7749bd8` | C1: board frame, terrain exits, structured attacks, victory, all boards |
| `db47ad41a2` | C2: per-player filtered views through engine-client seats |
| `6d7a51261c` | C3: typed command path, engine-validated |
| `3c5b63d9f6` | C4: interactive play UI |
| `f5a2142ea6` | C5: cross-play verified |
| `1c425f6378` | C6: engine fixes, reconnect, replay scrubber, polish |
| (this) | Final report; live end-to-end test waits for a unit state change before stopping |
