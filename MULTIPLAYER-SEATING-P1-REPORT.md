# Multiplayer seating — P1: per-seat join tokens + a spectator token (fork)

Branch `feature/multiplayer-seating` (from `feature/arena-wiring`), commit `3489903029` (+ `abcb47b4df`, the sample
fixture byte-synced with the manager). Never pushed.

## What changed

- **`s7.seat-request/1`** (`seat-request.json` beside `scenario-input.json`, or `--seat-request FILE`): the factions a
  human flies (each with its unit id, checked against the scenario-input) and `joinDeadlineSeconds` (5–86400). Read
  strictly (`S7Seats.read`); a bad one fails the launch (exit 2). The scenario-input's unit/pilot payloads are untouched.
- **`s7.seat-grants/1`** (`seat-grants.json`, written once the game is loaded, owner-readable, atomic move): per human
  seat `{faction, side, unitId, playerId, token}` and one `spectatorToken`. Tokens: 24 random bytes (base64url), per
  bout, prefixed with what they open (`a-101-…`, `watch-…`). This file is the launch's answer — the manager's local
  orchestrator waits for it.
- **`GatewayMain.openHumanSeats`**: grants issued → seats and the omniscient feed closed to anyone without a token →
  Princess on every other combatant at once (`ScenarioSeeder.connectPrincessExcept`, whatever `--bots`/MMS say) →
  `S7SeatFallback` armed → the file written (so every token in it already works).
- **`SeatManager`**: with grants, only granted seats open, each only with its own join token (`seat-token-needed`,
  `bad-seat-token`, `princess-seat`); the same link reopens a held seat from another tab/device. Claims and Princess
  take-overs decide under one lock.
- **`S7SeatFallback`**: at the join deadline Princess takes every unclaimed seat; after it, a seat whose player leaves
  (or whose browser stays away past `--seat-grace`) too. A bout never waits on a human.
- **`GatewayServer`**: a connection watches only with `/ws?watch=<spectator token>` (and `/state?watch=`); a watcher
  stays read-only (`read-only` for every command). `hello` 0.10 adds `seatTokens`, `watchToken`.
- **`CommandHandler`**: a seat orders only its own player's units (`not-your-unit`). Whose unit it is is a seat /
  authorization question, like a spectator's `read-only`; rules (out-of-turn moves, illegal paths) still go to the
  engine, which stays the only rules authority. `SeatCommandTest` step 1 updated accordingly.
- **Client 0.10**: join link `/?seat=<faction>&token=<join token>`, watch link `/?watch=<token>` (carried onto the
  socket URL); the "Play as" picker hidden for token-only bouts.

## Tests

- `S7SeatsTest` (5): the manager's sample request reads; nine malformed/foreign requests refused; one prefixed token
  per human seat + a spectator token, none repeating over 50 issues; grants round-trip through the file; locate.
- `S7SeatTokensLiveTest` (live 2v2 at The Sortek, Kai + Dex human, Princess on Mara + Ivo): no feed and no seat without
  a link; `/state` gated; Kai's token opens Kai only and orders 101 only (`not-your-unit` for 201 and ally 102); the
  same link reopens from a second tab; the watcher sees all four units and every command is `read-only`; Dex unclaimed
  → Princess at the deadline and the link is then `princess-seat`; Kai leaves after it → Princess.
- Full `:megamek:gatewayTest`: **128 tests, 0 failures** (cross-play included). Client `npm run build` (typecheck,
  vitest incl. the wire-contract test, vite) green.

## Known limit

MegaMek's TCP port still admits a Java client by player name (MegaMek has no per-player password). Keep the game port
unreachable from players' machines and hand out only the web links (README, "Human seats and watch links").
