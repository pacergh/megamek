# Integration I1 — the gateway consumes `s7.scenario-input/1` (2026-11-08)

Branch `feature/integration` (off `feature/web-client`). Fork-only work; the manager is untouched by this milestone.

## What was confirmed against the manager's code (not the prompt's summary)

| Item | Actual value (manager source) |
|---|---|
| Contract string | `s7.scenario-input/1` (`src/lib/megamek/contracts.ts`) |
| Sidecar | `<workDir>/<boutId>/scenario-input.json` beside `scenario.mms` (`orchestrator.ts`, `LocalProcessOrchestrator.launch`); workDir defaults to `$TMPDIR/s7-games` |
| Unit correlation | `sides[].unit.externalId` = the MMS unit `id:` = 101 (side a) / 201 (side b) (`scenario.ts`, `EXTERNAL_ID`). MegaMek's `EntityDeserializer.assignID` makes that the entity id. |
| Pilot fields | `name, callsign, gunnery, piloting, edge, toughness, initiativeModifier, woundPenalty, hits`, all always present (`callsign` may be null) |
| MMS bout line | `# s7.bout: <boutId>` in the generated `.mms` |
| Factions / teams | one faction per side, named `"<stable>: <fighter>"`; the loader gives each its own team; `deploy: N` / `S` |
| Child process | spawned with **cwd = the bout's work dir** and the manager's environment inherited |

## What the gateway does now

- `S7ScenarioInput` reads the document (strict: every field required, unknown contract version refused, exactly sides
  `a`/`b`, distinct positive unit ids). `--scenario-input FILE`, or **automatically the `scenario-input.json` beside
  `--scenario`** (so the manager's documented command works unchanged). With only `--scenario-input`, the document's
  embedded MMS is loaded. A scenario whose `# s7.bout:` line names another bout is refused (stale sidecar guard).
  Any problem exits with status 2 before a server starts, so the orchestrator sees a failed launch, not a broken game.
- `S7PilotLine` runs on the freshly created game, **before the server publishes it** (`ScenarioSeeder.load(file,
  prepare)`), on the crew of the entity whose id is `unit.externalId`:
  - **edge** → the crew's `edge` pilot option; game option `edge` turned on (`Entity.shouldUseEdge` needs both).
  - **toughness** → `Crew.setToughness` for every crew slot; game option `toughness` on (consciousness rolls use it).
  - **initiativeModifier** → `Crew.setInitBonus`; game option `individual_initiative` on, because the engine adds a
    crew's own bonus only under individual initiative (`TurnOrdered`). In a one-unit-per-side duel nothing else changes.
  - **woundPenalty** (the manager's scenario comments list it as gateway-applied too) → +N to gunnery (incl. the RPG
    L/M/B values) and piloting, i.e. +N to every BattleTech target, capped at skill 8. A value ≥ 3
    (`S7PilotLine.UNCONSCIOUS_WOUND_PENALTY`, "the unconsciousness threshold") is **not** a modifier: the pilot is
    down (Critical) and starts unconscious; the engine resolves recovery as for any knocked-out pilot. I4 makes the
    manager export Critical as exactly that value.
  - The document's gunnery/piloting/hits are authoritative (identical to the MMS crew block for a generated
    scenario).
- Bot play for a campaign bout: a scenario whose first faction **has units** (every manager bout) has no watcher
  slot, so `--bots` now gives **every** faction a Princess (the spike scenarios' unit-less Observer still gets the
  watcher as before). In a campaign bout the bots never retreat (Princess' default forced withdrawal would leave the
  arena); a scenario's own bot settings still win.
- `--rounds N` without a watcher is now the **engine's own game turn limit** (`use_game_turn_limit` /
  `game_turn_limit`, `check_victory`): undecided after N rounds = a draw, decided by the victory checker, not the
  gateway.
- `--ws-port-offset N`: gateway port = the dedicated server's `-port` + N, so one gateway per bout server doesn't
  collide on 8080 (the orchestrator only substitutes `{port}`).

## Tests (all green)

`S7ScenarioInputTest` (10 tests): parses the manager-generated fixture (`gateway/scenarios/s7-sample-bout/`, produced
by the manager's own `buildScenarioInput`, so it is the real contract shape); refuses other versions, missing/null
fields, duplicate ids, wrong side names, empty bout id; finds the sidecar; refuses a scenario from another bout;
loads the fixture's `.mms` through MegaMek's real `ScenarioLoader` (Wolverine WVR-6R vs Shadow Hawk SHD-2H on
"AGoAC Maps/16x17 Grassland 2.board" — **the generated MMS loads cleanly**) and checks each crew's edge, toughness,
init bonus, hits, penalised skills, the three game options and that the engine will actually spend the Edge; the
Critical case starts unconscious with unmodified skills; skills cap at 8; a unit missing from the scenario is refused;
the round limit becomes the turn limit only when there is no watcher.

```bash
./gradlew :megamek:gatewayTest
```

```bash
cd megamek/gateway/client && npm test && npm run build
```

## Assumptions

- The wound penalty is applied as skill points (exactly "+N to targets" in the engine's arithmetic). Edge,
  toughness and individual initiative are always on for campaign bouts (zeros are harmless).
- "Unconsciousness threshold" = 3: canon has nothing between Wounded (+2) and Critical (down), so anything beyond +2 is
  Critical. A GM who types a manual wound penalty of 3–10 on a fighter without a sheet gets an unconscious pilot.
