# SPA export — S2: contract `s7.scenario-input/2`

**Repos:** campaign manager + fork, in lockstep · **Branches:** `feature/spa-export` in both

## The delta
`/2` = `/1` + one field per pilot:

```jsonc
"pilot": {
  "name": "Kai Vance", "callsign": "Vector", "gunnery": 3, "piloting": 4, "edge": 2,
  "toughness": 1, "initiativeModifier": 1, "woundPenalty": 1, "hits": 1,   // /1, unchanged
  "spas": [                                                                // /2, new
    { "id": "human_tro", "level": 1, "choice": "Mek" },
    { "id": "sniper",    "level": 1, "choice": null }
  ]
}
```

- `id` — a MegaMek pilot-option key (`[a-z][a-z0-9_]*`), at most once per pilot.
- `level` — ≥ 1; the rank the sheet holds it at (1 for on/off SPAs, which is every SPA mapped today).
- `choice` — a choice SPA's value, else `null`.
- Required in `/2` (an empty list is fine); every `/1` field is unchanged.
- Per-weapon gunnery was **not** added: the manager's Gunnery specialities aren't weapon classes (see
  the manager's `docs/FEATURE-SPA-MAPPING.md` §6).

## Manager (`src/lib/megamek/contracts.ts`, `scenario.ts`)
- `SCENARIO_INPUT_CONTRACT = "s7.scenario-input/2"`, `SCENARIO_INPUT_CONTRACT_V1` kept;
  `scenarioInputSchema` (/2), `scenarioInputSchemaV1`, and `anyScenarioInputSchema` (either).
- `ScenarioFighter.spas` (optional); the generator writes `/2`, lists SPAs in the MMS comment lines
  and leaves the MMS crew block as it was.

## Gateway (`S7ScenarioInput`)
- Loads both versions (`SUPPORTED`); a `/1` pilot reads with `spas = []`; a `/2` pilot without the
  field is a contract mismatch; unknown versions are refused before parsing.
- Validates SPAs: id shape, level ≥ 1, non-blank choice, no duplicates per pilot.

## The contract test
- The manager's generator writes `tests/fixtures/s7-sample-bout-v2/` (`scenario-input.json`,
  `scenario.mms`); the fork holds byte-identical copies in `megamek/gateway/scenarios/s7-sample-bout-v2/`.
- Manager `tests/megamek-contract-fixture.test.ts`: the fixture is today's generator output, it
  validates as `/2`, the fork's copy is byte-identical (when the fork is beside it), and the fork's
  `/1` sample still validates.
- Fork `S7ScenarioInputTest`: reads `/1` (no SPAs) and `/2` (SPAs, choice), refuses `/3`, a missing
  contract, a `/2` without `spas`, and malformed SPAs.

## Gates
Manager `typecheck` ✓ `lint` ✓ `test` ✓ (891) `build` ✓ · Fork `:megamek:gatewayTest` ✓ (94, cross-play included).
