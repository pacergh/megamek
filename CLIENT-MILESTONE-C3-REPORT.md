# Client milestone C3 — the command / write path

Branch `feature/web-client`. Protocol **`mm-spectator/0.4`**. Decision log: `megamek/gateway/client/NOTES.md` (C3).

## What works
- **Typed command contract** (`Commands.java` ↔ `protocol.ts` `COMMAND_RECORDS`, enforced by the contract test,
  strict server-side parsing). Every request may carry a `requestId` echoed in the reply.
- **Queries** answered by the engine's own client-side code on the seat's filtered game — the same code behind the
  Java client's displays: `moveOptions` (movement envelope: every legal end hex with MP and walk/run/jump), `planMove`
  (A* path to a hex + final facing, step by step with legality), `planAttack` (to-hit number and reason per weapon,
  can-fire, ammo).
- **Commands** become the Java client's own packets: `done` (ready / acknowledge a phase), `move` (the planned path;
  no destination = stand still), `fire` (weapon attacks with the linked ammo, optional torso twist; empty = no attack,
  also ends a physical turn), `deploy`.
- **The engine is the only judge.** The gateway forwards illegal commands; the server refuses moves of someone
  else's unit or out of turn (and re-sends the turn), and recompiles an over-long path, stopping at the first illegal
  step. `ack.sent` means "handed to the engine"; acceptance is visible in the following states.

## Tests (live server + real seats over WebSocket)
- `SeatCommandTest.browsersPlayARoundAndTheEngineAppliesItLikeAJavaClientsTurn`: both browsers acknowledge phases with
  `done`, move (envelope → plan → move; the plan equals a `MovePath` built directly with the Java client's API, and
  the server's resulting position and facing equal the plan), fire every weapon that has a to-hit number (every
  declared weapon is in the engine's resolved attacks) and end the physical turn.
- `SeatCommandTest.illegalCommandsAreRefusedByTheEngineNotTheGateway`: spectator command → `read-only`; unknown unit →
  `no-such-unit`; unknown field → `bad-request`; moving the enemy's unit and moving out of turn are forwarded and
  refused by the server (nothing moves, still the mover's turn); a too-long path is planned `legal:false`, sent anyway
  and clipped by the server at the last legal step.
- Repeated 3× together with the seat tests: stable. Gates at commit: gatewayTest 27/27, client 91/91, build green.
  Contract drift in `Commands.java` verified to fail the client build.

## Stubbed / limits
- No browser UI for commands yet (that is C4); this milestone is the wire + gateway + tests.
- Aerospace movement envelopes: `unsupported`. Physical attacks other than "none": C4.
- `planAttack` to-hit numbers don't include modifiers from other attacks declared in the same turn (the Java client
  adds its pending attacks to the game before computing; the server's resolution always includes them).
- Sub-steps (a) ready/end-turn, (b) movement, (c) firing landed in one commit (shared contract + protocol bump; a
  split would leave a commit with a failing client contract test). Each has its own test coverage.

## How to run / test
```bash
./gradlew :megamek:gatewayTest --tests 'megamek.gateway.SeatCommandTest'
```
```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewayTestCloseDuel.mms -port 2346"
```

## Needs you
Nothing blocking.
