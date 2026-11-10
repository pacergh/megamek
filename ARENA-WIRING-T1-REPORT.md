# Arena wiring — T1: Team seating and the live bouts

Part of the cross-repo arena-wiring run (2026-11-10); the full picture is `ARENA-WIRING-REPORT.md` (fork, and the platform `outputs/`).

## Live bouts (T1) — real dedicated server, Princess on every combatant

Each the manager's own generated scenario, played by `S7Live*Test` (one class each: live games in one JVM
cross-talk through the engine's static server). Checked for every one before anyone joins: the arena's board
size; every unit's player = its faction; Edge and SPAs on the crew (e.g. Kai's `sniper`); a zoned side's starting
position = its zone; and after deployment, every unit's first hex inside its zone. At `-Ps7LiveRounds=15`:

| bout | board | result |
|---|---|---|
| **1v1** (`/2` → `bout-result/1`) — Kai (Jenner, jumps) vs Dex (Commando) | The Highmount 16×17 (ours) | Kai won, round 4: the Commando's pilot ejected; the Jenner untouched |
| **2v2** — Kai & Mara vs Dex & Ivo | The Sortek 22×19 (ours), zones 1/2 | side **B** won by ejection, round 8: Ivo Brandt **2 kills** (`killedBy` 202 on both A units, out rounds 4 and 8) |
| **4v4** at Defiance Arena | 36×25 (ours), north/south gates; units deployed rows 1–2 and 24–25 | turn-limit draw at 15: four units out (rounds 3, 10, 11, 12), kills credited both ways |
| **FFA**, six entrants at Defiance | 36×25, one pen or gate each | turn-limit draw at 15: two out (rounds 7, 11), **Kai 2 kills** |

Every result arrived signed at the mock manager endpoint as the right contract with per-combatant detail
(`build/gateway-s7-multi/*.result.json`). Engine note: a duel's round-0 deployment phase is skipped and its units
deploy during round 1 (already so in the earlier duel live tests); `/3` bouts deploy in round 0.

## Gates and conformance

- **Manager** (final): `typecheck` ✓ `lint` ✓ `test` ✓ **1,192** (114 files, Postgres integration included) `build` ✓.
  **R7 conformance passes** (`tests/conformance.test.ts`, 5) — the bridge fields are unchanged.
- **Fork:** `:megamek:gatewayTest` ✓ (122 tests, cross-play included, the four live bouts at 5 rounds).
  One `CrossPlayTest` timeout seen under load during M1 (a timing flake: it passed alone and in later full runs).
