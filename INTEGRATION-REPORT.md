# MegaMek gateway ↔ Solaris VII campaign manager — integration report (2026-11-08)

**Bottom line: the loop works.** A GM launches a scheduled bout in the campaign manager; a real MegaMek server (the
fork's slim dist) loads the manager's generated scenario, applies the campaign's pilot line, plays the bout (Princess
on both sides, or two humans in the web client), and posts a signed `s7.bout-result/1` back; the manager verifies it
and updates the fighters' records and wounds, the 'Mechs, the purses and ledger, the standings, training points and
the campaign log, then stops the server. Three real bouts went through it (two board packs, a destruction and two
ejections). Nothing is pushed; both repos have local `feature/integration` branches.

Milestone reports: `INTEGRATION-I1-REPORT.md`, `I2`, `I3`, `I5` (fork root) and `INTEGRATION-I4-REPORT.md` (manager
root).

## Licence wall

The fork (GPLv3) holds all gateway, engine and art code. In the manager only `src/lib/character.ts` (the wound fix),
its tests, `.env.example` / `.env`, and the notes and report describing them changed. No code crossed in either
direction: the two programs only exchange `s7.scenario-input/1` (a file the orchestrator writes) and
`s7.bout-result/1` (a signed HTTP POST). The fork's sample `scenario-input.json` is the manager generator's output
(contract data), and the manager's verifier was run over the gateway's real output from a throwaway script outside
both repos.

## What works end to end

| Step | Where | State |
|---|---|---|
| GM schedules a bout and clicks "Launch game server" | manager UI | works (one manual click) |
| Orchestrator writes `scenario.mms` + `scenario-input.json`, starts `megamek-server.sh --scenario {scenario} -port {port} --ws-port-offset 6000 --bots --rounds 30` with the app's environment | manager `local` orchestrator, config only | works |
| MegaMek's real `ScenarioLoader` loads the generated `.mms` | fork dist | **loads unchanged** (AGoAC and Solaris VII board packs, quoted names, `id:`, `crew:`, `deploy:`) |
| Gateway reads the sidecar, applies edge / toughness / initiative / wound penalty to entity `externalId` (101 / 201), turns on the options the engine needs for them | fork, I1 | works; logged as `Pilot line:` |
| Play: Princess both sides (or humans: seats by faction name) under the engine's 30-round turn limit; ejection concedes; MegaMek unit icons with attribution in the web client | fork, I1/I3/I5 | works |
| At the victory phase: `s7.bout-result/1` built from the view model + engine verdict, written to `bout-result.json`, POSTed with `X-S7-Signature: sha256=<HMAC>` | fork, I2/I5 | works |
| Manager verifies the signature, applies the result as the launching GM, stops the server | manager (unchanged code) | works: records, wounds, injured status, 'Mech damage/destroyed, purse/show money/repairs/upkeep ledger, standings points, TP, log events "MegaMek result: …", session "Result received (…)" |
| Wound numbers to canon; Critical exports the unconsciousness threshold the gateway enforces | manager I4 + fork I1 | works (tests on both sides) |

## How to run and reproduce

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/megamek-fork" && ./gradlew :megamek:gatewayServerDist -PgatewayBuildClient
```

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/solaris7-campaign-manager" && npm run db:migrate && npm run db:seed
```

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/solaris7-campaign-manager" && npm run dev
```

Then sign in at <http://localhost:3000/signin> as `gm@seed.example.test` (dev login), open a scheduled bout in
"Solaris Demo (seed)", click **Launch game server**, optionally watch at <http://localhost:8346/>, and reload the bout
page a minute later. `INTEGRATION-I5-REPORT.md` has the SQL check, log locations and the human-play variant.

Without the manager (fork only): the live test plays the sample bout against a signature-checking mock endpoint.

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/megamek-fork" && ./gradlew :megamek:gatewayTest --tests 'megamek.gateway.S7*'
```

or by hand, writing `bout-result.json` beside the sample:

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/megamek-fork" && ./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout/scenario.mms --bots --rounds 30 -port 2346"
```

Gates at the final commits — fork: `./gradlew :megamek:gatewayTest` 62 tests ✓, `npm test` 118 ✓ + `npm run build` ✓
in `megamek/gateway/client`; manager: `npm run typecheck` ✓, `npm run lint` ✓, `npm test` 466 ✓, `npm run build` ✓.

## Configuration (manager `.env`, documented in `.env.example`)

`MEGAMEK_ORCHESTRATOR=local`; `MEGAMEK_SERVER_COMMAND='<fork>/megamek/build/gateway-server/megamek-server.sh' --scenario
{scenario} -port {port} --ws-port-offset 6000 --bots --rounds 30`; `MEGAMEK_GATEWAY_SECRET` (random, shared: the
manager verifies with it, the inherited server environment signs with it); `MEGAMEK_RESULTS_URL` and
`MEGAMEK_UNIT_ART_DIR`, which only the game server reads.

## Fixes the real runs needed

- **No `.mms` loader fixes were needed.** Board paths, unit names and skill fields loaded as generated.
- The documented `java -jar …` command could not work from the orchestrator's cwd → `megamek-server.sh` launcher.
- The result POST was silently dropped by Next/Node (JDK client's `h2c` upgrade offer) → HTTP/1.1, and a test mock that
  behaves like Node.
- An ejected pilot kept a beaten side alive → campaign bouts use the engine's "ejected pilots flee".
- The dist lacked the seed's 'Mechs → added; `-PgatewayAllUnits` for real campaigns.
- Pre-existing flaky `CrossPlayTest` (its `/victory` needed a `/defeat` that never came) → engine turn limit.

## What's stubbed or manual

- **The launch is a click.** It is a GM server action in the manager, and the orchestrator must live in the Next
  process that later stops the server, so it can't be driven from a script without a manager change.
- **Seats are not tied to accounts.** Anyone who can reach the bout's gateway can take a seat (MegaMek's own trust
  model; `--seat-key` exists but the manager doesn't issue keys yet).
- **The manager shows the MegaMek port** (`localhost:2346`), not the web client's (`+6000`); players need the URL.
- **Critical (incapacitated) is flagged, not blocked, on the sheet:** `checks.ts` / the sheet UI should refuse such
  rolls (outside the one file the brief allowed).
- **Salvage** is never proposed by the gateway (the GM decides in the manager, as before).
- Results arrive once; a POST that fails after all retries stays in `bout-result.json` for the GM's paste box.

## Assumptions made (no one was available to ask)

- Wound penalty = +N to gunnery and piloting (exactly "+N to BattleTech targets"); **3 is the unconsciousness
  threshold** (canon stops at +2): the manager exports Critical as 3, the gateway starts that pilot unconscious.
- Edge, toughness and individual initiative are always on for campaign bouts; Princess never retreats; ejecting
  concedes.
- A 'Mek "destroyed" only through its pilot's death or ejection is reported `damaged` (it goes to repair), while a
  lost center torso or engine is `destroyed`.
- The art is used under CC BY-NC-SA 4.0 on the stated basis that the platform is non-commercial; it is read from the
  operator's mm-data, never bundled, always attributed.

## Next steps

1. **Per-match container orchestration (hosting).** This is where Docker/Colima finally comes in (this Mac has
   neither yet). Build `docker/gateway/` (untested since the spike) with mm-data as a build context; run one container
   per bout with the scenario files mounted, `MEGAMEK_RESULTS_URL` / `MEGAMEK_GATEWAY_SECRET` injected, and the
   ports owned by the platform. Add a third orchestrator in the manager (same `launch/status/stop` interface; e.g. Fly
   Machines or ECS tasks) that also returns the web client URL. Locally first: `brew install colima docker`, then
   `colima start`.
2. **Seat ↔ player binding:** the manager issues a per-seat key (or a signed seat token) to each fighter's player
   and shows "Open the game" links; the gateway checks it on `join` (`--seat-key` today is one key per server).
3. Show the web client URL (port + offset, or the orchestrator's reported URL) on the bout page.
4. Enforce Critical in `checks.ts` and the sheet UI; decide whether GMs may override.
5. Idempotency: a re-POST for a bout whose result is already recorded gets 404 "no-running-game" today (the session
   is stopped); a 200 "already recorded" for the same `gameId` would make a gateway retry after a lost response
   cleaner (the gateway already treats the 404 as final, so nothing is recorded twice).
6. Concurrency check: two bouts at once (ports 2346/2347 → web 8346/8347) and the bout's `TMPDIR` work dirs.
7. Upstream candidates: the four C6 engine fixes, and possibly the generic `ScenarioSeeder` no-watcher/turn-limit mode.

## Commits

| Repo | Commit | |
|---|---|---|
| fork | `b2996dd167` | I1: scenario-input consumed (pilot line, sidecar, all-bot bouts, turn limit, ws port offset) |
| fork | `53af7f8f26` | I2: signed `s7.bout-result/1` at game end; dist launcher |
| fork | `fd07588c74` | I3: unit icons from mm-data with attribution (`mm-spectator/0.6`); CrossPlayTest fix |
| manager | `68f7686` | I4: wound track to canon; local orchestrator configuration |
| fork | `9481964140` | I5: real bouts; HTTP/1.1 POST, ejection concedes, seed units in the dist |
| fork | (this) | Integration report |
