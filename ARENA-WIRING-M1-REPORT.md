# Arena wiring — M1: Multi-unit contract s7.scenario-input/3 + s7.bout-result/2 (both repos)

Part of the cross-repo arena-wiring run (2026-11-10); the full picture is `ARENA-WIRING-REPORT.md` (fork, and the platform `outputs/`).

## The contract delta (M1)

**`s7.scenario-input/3`** (manager `src/lib/megamek/contracts.ts` ↔ fork `S7ScenarioInput.java`, loaded into one
model with `/1` and `/2`):
- `sides[]`: `{ side, deploy, zone, units[] }` — each `units[]` entry a combatant `{ faction, unit, pilot }`: its own
  MMS faction (= MegaMek player, so each is its own seat or Princess), the `/1` unit reference and the **`/2` pilot
  line unchanged** (Gunnery/Piloting/Edge/Toughness/initiative/wound penalty/hits + `spas`).
- **Shapes:** a team bout = sides `a`, `b` of **1–4** units; a free-for-all = **3–12** one-unit sides `a`…`l`.
  Sides in order; unit ids distinct (side index × 100 + n: 101–104, 201–204, 301…); faction names distinct.
- New fields: `format` (the manager's fight formats: `one_v_one` … `ffa`, `handicap`, `relay`); per side `zone`
  (a deployment zone painted on the board, 1–31, or `null` = the edge); `boardTiles` (`null`, or `{cols, boards[]}`
  for a tiled board — Ishiyama — whose first tile `board` names).
- MMS: one faction per combatant; team bouts on MMS teams 1/2, an FFA on team 0 ("no team": everyone's enemy);
  a zoned side deploys `Any` in the MMS and the gateway puts it in the zone.

**`s7.bout-result/2`** (the gateway's answer to a `/3` bout): `units[]` = every combatant `{ side, externalId, state,
armorRemaining/Max, internalRemaining/Max, pilot {hits, dead, ejected}, outRound, kills, killedBy }`; `outcome.winner`
a side id or `draw`. `outRound` = the round the unit went out (null if still in), noted by `S7Bout` each report
phase; `kills`/`killedBy` from the engine's kill credit, limited to the bout's own units.

**Backward compatibility:** `/1` and `/2` still load in the gateway (read as two one-unit sides, format
`one_v_one`, no zone) and still validate in the manager; a duel still gets `s7.bout-result/1`, unchanged. A 1v1
stays on `/2` everywhere in the manager. Cross-repo fixtures (byte-identical, both sides test): a 2v2, a
four-entrant FFA, the `/2` result sample (the fork checks its records serialize to exactly that JSON), and the four
live bouts' scenarios.

## Gates and conformance

- **Manager** (final): `typecheck` ✓ `lint` ✓ `test` ✓ **1,192** (114 files, Postgres integration included) `build` ✓.
  **R7 conformance passes** (`tests/conformance.test.ts`, 5) — the bridge fields are unchanged.
- **Fork:** `:megamek:gatewayTest` ✓ (122 tests, cross-play included, the four live bouts at 5 rounds).
  One `CrossPlayTest` timeout seen under load during M1 (a timing flake: it passed alone and in later full runs).
