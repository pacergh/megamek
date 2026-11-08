# Integration I5 — real bouts, end to end (2026-11-08)

Fork `feature/integration` + manager `feature/integration`. **The loop works**: a GM clicks "Launch game server" on a
bout in the campaign manager; the local orchestrator writes the generated `.mms` and `scenario-input.json` and starts
the fork's slim server; MegaMek's real loader loads the bout, the gateway applies the pilot line, Princess plays both
sides, and at the victory phase the gateway POSTs a signed `s7.bout-result/1` back; the manager verifies it, records
the result as the launching GM (records, wounds, 'Mech status, purses, ledger, standings, training points, the
campaign log) and stops the server.

## The three real bouts (seed campaign "Solaris Demo (seed)")

| Bout | Board | Game | Result as ingested |
|---|---|---|---|
| Dex Orlov (Shadow Hawk SHD-2H) vs Tomas Reyes (Griffin GRF-1N) | AGoAC Maps/16x17 Grassland 2 | 21 rounds | A wins, `destroyed`: Griffin wrecked → 'Mech destroyed; Shadow Hawk 92/152 armor → damaged; W-L 1-1 / 0-2; Starlight Racers +2,000 purse −360 repairs −240 upkeep, Arena House +360 show money −220 upkeep; standings Dex 3 pts; +2 TP each; log "MegaMek result: …"; session stopped "Result received (destroyed)" |
| Ana Lisk (Enforcer ENF-4R) vs June Park (Hunchback HBK-4G) | AGoAC Maps/16x17 Grassland 2 | 17 rounds | B wins, `ejected`: Ana ejected with 4 pilot hits → **4 wounds, status active → injured**; the abandoned Enforcer (CT intact) → damaged, not destroyed; June 1-0-1, 4 pts; purses moved |
| Kai Vance (Wolverine WVR-6R) vs Dex Orlov (Shadow Hawk SHD-2H), scheduled in the UI at venue Hartford Gardens | **Solaris VII Maps/16x17 Hartford Gardens** | 7 rounds | A wins, `ejected` (ended at the ejection, see fix 3): Dex 2 → 3 hits → 1 new wound |

An earlier attempt of the first bout (before fix 2) also played to the end: 12 rounds, Dex auto-ejected from a
wrecked Shadow Hawk, `winner b, ejected`, pilot `ejected: true` with 4 hits; it was written to disk but not
delivered. The GM's **Stop** button then stopped that server cleanly (SIGTERM) and the bout was relaunched.

`megamek/gateway/docs/sample-s7-bout-result.json` is the real document the second bout delivered.

## What the first real run found and fixed

1. **The orchestrator's cwd.** It starts the command in the bout's temp dir, and MegaMek reads `data/`, `mmconf/`,
   `logs/` from its cwd, so the `java -jar …/MegaMekServer.jar` line from the manager's report would not find its
   data. Fixed in I2/I4: the dist's `megamek-server.sh` launcher, which the manager's `.env` now uses.
2. **The result POST never reached Next.js.** `java.net.http.HttpClient` defaults to HTTP/2 and sends `Upgrade: h2c`
   on plain http; Node's HTTP server drops an upgrade request it has no handler for, without a response ("header
   parser received no bytes"). The JDK test endpoint ignored the header, so the mock tests passed. Fixed: the
   reporter speaks HTTP/1.1; the mock endpoint now drops upgrade offers like Node, with a test proving the default
   client fails against it.
3. **An ejected pilot kept the bout going.** The ejected MekWarrior stays on the map as a unit, so the losing side
   is not out (bout 2 ran a round past the ejection; the cross-play notes saw such stalls last up to the turn
   limit), and hits the pilot takes afterwards would never reach the result. Campaign bouts now turn on the engine's
   own "ejected pilots flee" option: in a Solaris duel ejecting concedes. Bout 3 ended at the ejection.
4. **Slim dist units.** It shipped 8 'Mechs; the seed campaign uses Centurion, Shadow Hawk, Griffin and Enforcer
   too. Added (12 now), plus `-PgatewayAllUnits` to ship every unit file for real campaigns. A stray local
   `bout-result.json` is kept out of the dist.

**The generated `.mms` met MegaMek's real loader without a single loader change**: quoted YAML scalars, the
`"<pack>/<board>.board"` path (resolved against the boards directory after the scenario's own directory), unit names
as "Chassis Model", `id:` → entity id, `crew:` name/callsign/gunnery/piloting/hits and `deploy: N|S` all loaded as
generated, on both an AGoAC and a Solaris VII board pack.

## Run it yourself

Prerequisites: Java 21, Node 20+, the local Postgres the manager uses, `../mm-data` next to the fork.

Fork, once (and after gateway changes):

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/megamek-fork" && ./gradlew :megamek:gatewayServerDist -PgatewayBuildClient
```

Manager (its `.env` already holds the integration values; see `.env.example`):

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/solaris7-campaign-manager" && npm run db:migrate && npm run db:seed
```

```bash
cd "/Volumes/StorageDeck/Claude Projects/claude-code/solaris7-campaign-manager" && npm run dev
```

Then the one manual step (a GM action in the browser):

1. Open <http://localhost:3000/signin>, dev login as `gm@seed.example.test`.
2. Campaign "Solaris Demo (seed)" → Bouts → a scheduled bout (or schedule one: the map is a board path such as
   `Solaris VII Maps/16x17 Hartford Gardens`).
3. Click **Launch game server**. Optional: watch it live at <http://localhost:8346/> (port + 6000).
4. Within a minute or two (Princess plays at full speed) reload the bout page: the result is recorded "from
   MegaMek", and the MegaMek panel shows the session stopped with "Result received (…)".

Check the outcome without the UI:

```bash
psql "postgresql://solaris7:devpassword@localhost:5432/solaris7_campaign" -c 'select b."mapName", b.status, b.winner, b."fighterAWounds", b."fighterBWounds", b."mechADamage", b."mechBDamage", g.state, g.detail from bouts b join game_sessions g on g."boutId" = b.id where g.orchestrator = $$local$$ order by g."createdAt"'
```

The gateway's own log is `megamek/build/gateway-server/logs/megamek.log` (look for `Pilot line:`, `Bout … over`), and
each bout's files (`scenario.mms`, `scenario-input.json`, `bout-result.json`) are in `$TMPDIR/s7-games/<boutId>/`.

For **human play** instead of Princess, drop `--bots --rounds 30` from `MEGAMEK_SERVER_COMMAND` in the manager's
`.env` and restart `npm run dev`; after Launch, the two players open `http://localhost:8346/` and take the seats
named after their factions ("Stable: Fighter"). The result flows back the same way when the game ends.

## Gates

Fork: `./gradlew :megamek:gatewayTest` (62 tests) and `npm test && npm run build` in `megamek/gateway/client` (118
tests). Manager (I4, unchanged here): typecheck, lint, 466 tests, build.
