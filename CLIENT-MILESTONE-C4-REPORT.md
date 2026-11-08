# Client milestone C4 — interactive client UI

Branch `feature/web-client`. Protocol **`mm-spectator/0.5`**. Decision log: `megamek/gateway/client/NOTES.md` (C4).

## What works
A seated browser can play a MegaMek game through an **Orders** panel and the board:
- **Movement:** select a unit (auto-selected when it's the only one) → the engine's movement envelope (walk / run /
  jump colours, MP per hex) → hover shows the engine's path → click to plan → click again or R / Shift+R to turn →
  Enter / Move; Stand still. Units that walk on this turn first click a deployment hex (entry facing adjustable).
  Backwards and Jump gears.
- **Firing:** click an enemy → weapon table with the engine's to-hit numbers (reason on hover) and ammo; usable
  weapons pre-ticked → Fire N; No attack.
- **Physical:** click an adjacent enemy → punch/kick/push with to-hit and damage → Attack; No attack.
- **Deployment phase** (when a game has one): pick a legal hex, rotate, Deploy. **Other turn phases:** Pass.
- **Turn/phase state:** "Your turn" / "Press Done" badge, ▶ in the title, highlighted Orders panel, "waiting for X",
  per-player done flags in report phases, and a notice if the server does not accept an order (still your turn 4 s
  later).
- Spectator mode unchanged.

Gateway additions: physical attack planning/declaration, deployment options, `pass`, walk-on deployment in movement,
`PlayerView.done`. All through engine code; the server validates every order.

## Verified live
Two in-app browser tabs (Red, Blue) on `GatewayTestCloseDuel.mms`, by real clicks: plan + turn + move, stand still,
move adjacent, firing table with engine numbers, both kick (engine resolved both: hits for 12 and 15), report fire
lines, Done/Done through the end report into round 1. Found and fixed on the way: attacker ids were 0 in seat views
(`Report.subject` is transient → ids now from the engine's markup), the Orders panel overlapped the Players panel,
and the header showed a stale "acting" player in report phases.

## Tests
`SeatCommandTest` gained physical attacks (both kicks resolved by the engine) and walk-on deployment (deployment
zone hexes per side; the plan starts with DEPLOY; the spectator sees both units where they were deployed), plus a
seat-view attacker-id check. Client: order modes/actors, geometry helpers, request correlation, plan drawing.
Gates at commit: gatewayTest 30/30, client 109/109, build green.

## Stubbed / limits
- Torso twist, aimed shots, ammo/mode switching, called shots, charges/DFA/clubs, artillery, aerospace movement,
  multi-target secondary modifiers in the preview: not in the UI (the server still resolves everything correctly).
- Deployment elevation choices (bridges, buildings, water) are not offered; walk-on placement uses elevation 0.
- `PlayerSeatViewTest` was flaky once in a full run; hardened (see NOTES), not reproduced since.

## How to run
```bash
./gradlew :megamek:runGateway -PgatewayBuildClient -PgatewayArgs="--scenario gateway/scenarios/GatewayTestCloseDuel.mms -port 2346"
```
Open <http://localhost:8080/?seat=Red%20Team> and, in another tab or browser, <http://localhost:8080/?seat=Blue%20Team>.

## Needs you
Nothing blocking.
