# SPA export — final report

**Class features → MegaMek Special Pilot Abilities, across both repos.**
Manager `feature/spa-export` (from `feature/rpg-v2-cleanup`): `a27719d` S1 · `4dd7d48` S2 · `67f56ce` S3.
Fork `feature/spa-export` (from `feature/web-client-mines`): `4fbe838635` S2 · `ad913543e4` S4 · this report.
Nothing pushed. Milestone reports: `SPA-EXPORT-S1/S3-REPORT.md` (manager), `SPA-EXPORT-S2/S4-REPORT.md` (fork).

## 1. The feature → SPA mapping (S1)
`docs/FEATURE-SPA-MAPPING.md` in the manager, with `src/lib/megamek/spas.ts` as its data, gives every
class feature, all 68 subclass features and all 11 feats exactly one treatment:

| Treatment | Count | Examples |
|---|---|---|
| **SPA — match** (exported) | 3 | Marksman *Steady Aim* → `sniper`; Gladiator *Charge* → `melee_specialist`; Officer *Master Tactician* → `tactical_genius` |
| **SPA — judgment ⚑** (exported) | 10 | see the list below |
| **bridge** (already in the pilot line) | 6 | Iron Constitution → Toughness, Lucky → Edge, Quick Reflexes → initiative, Cockpit-Trained → Gunnery/Piloting, Hardened / Tough → wound track |
| **game option** (not per pilot) | 3 | Called Shot → TacOps called shots; Evasive Ace, Light-'Mech Evasion → skilled evasion |
| **house SPA / table rule** | the rest of the cockpit features | Jockey, Ace, Riposte, Deadeye, One Shot, Blitz… (2 of them ⚑) |
| **off-cockpit** | most Technician / Scout / Officer / Soldier features | repairs, contacts, on-foot combat |

### The `[app-written — confirm with John]` list
Exported:
1. MechWarrior *Push the Machine* → `hot_dog` (once per bout "ignore a heat point" → always-on −1 to heat targets).
2. Duelist *Challenge* → `blood_stalker` (+PB vs a declared foe → −1 vs the designated target; the player declares it in the engine).
3. Duelist *Honor Duel* → `human_tro` (`Mek`) ("crit range widens" → +1 on crit determination vs 'Mechs).
4. Gladiator *Brutal Spectacle* → `melee_master` ("physical hits deal extra" → one more physical attack).
5. Striker *Fleet* → `maneuvering_ace` (the disengage half; adds no MP).
6. Scout *First Strike* → `atow_combat_sense` (seize initiative once per combat → best two of three init dice, always).
7. Scout *Keen Senses* → `eagle_eyes` ("spot the hidden" → an active probe of its own).
8. Recon-Pilot *Spot the Weakness* → `human_tro` (`Mek`).
9. Commander *Initiative Buff* → `atow_combat_sense` (the alternative, a commander-initiative command bonus, needs a new field).
10. Feat *Duelist's Honor* → `blood_stalker`.

Not exported, though the classes doc says Focused Fire "maps to a pilot SPA":
11. MechWarrior *Focused Fire* / *Master Jockey* stay house SPAs: the nearest SPA (Weapon Specialist) needs a
    named weapon, and the manager holds 'Mech references, not loadouts.

Engine notes for John: Tactical Genius and Blood Stalker need a player action in the engine (ask for the
reroll / declare the target), so with Princess or a client that doesn't offer it they are inert;
Eagle's Eyes and Maneuvering Ace are only partially implemented in MegaMek (its own SPA catalogue).

## 2. The `/2` contract delta (S2)
`s7.scenario-input/2` = `/1` + `sides[].pilot.spas: [{ id, level, choice }]` — `id` a MegaMek pilot-option key
(`[a-z][a-z0-9_]*`, once per pilot), `level` ≥ 1 (1 for every SPA mapped today; where two features grant the
same SPA the higher wins), `choice` a choice SPA's value or `null`. Required in `/2` (may be empty); **every `/1`
field unchanged**. The gateway loads **both** versions (a `/1` pilot reads with no SPAs). Per-weapon gunnery was
not added (not cheap: the Gunnery specialities aren't weapon classes).

**Contract test:** the manager's generator writes `tests/fixtures/s7-sample-bout-v2/`; the fork carries
byte-identical copies in `megamek/gateway/scenarios/s7-sample-bout-v2/`. The manager test regenerates and
compares (and checks the fork copy is identical, and the fork's `/1` sample still validates); the fork's
`S7ScenarioInputTest` parses `/1` and `/2` and refuses `/3`, a `/2` without `spas`, and malformed SPAs.

## 3. How the manager exports (S3)
`spasForSheet` walks every class line of the sheet (multiclass included; a pre-multiclass sheet reads from its
single-class columns), each line's features at its level plus its subclass's, and every feat; it de-duplicates
by SPA id and sorts. The MegaMek service loads each fighter's sheet columns with the bout (read defensively;
no sheet → no SPAs); premades use their built sheets. The generator writes them into the `/2` sidecar and as an
MMS comment; the MMS crew block and the frozen §9 bridge fields are untouched.
**R7 conformance** now also proves, for every sheet in the sweep and the 400-draft walk, a valid, sorted,
traceable SPA list; that the SPAs are additive (same pilot line without them; minus `spas` the document is a
valid `/1`); and that the suite reaches all 10 exported SPAs.

## 4. How the gateway applies (S4)
`S7PilotSpas`, after `S7PilotLine`, on a `/2` bout: turns on the recommended options (pilot special abilities,
Edge, Toughness, RPG gunnery, separate artillery skill, individual + commander initiative), aligns the artillery
skill with gunnery, then sets each SPA on the crew — only abilities in the engine's pilot-advantage group (so
never Edge or implants), unknown ids skipped with a warning. Logged as `Pilot SPAs:` beside `Pilot line:`.
`/1` bouts are untouched.

## 5. The live-bout confirmation
- **Sniper, in the engine's own to-hit breakdowns** (`S7SpaLiveTest`, a real server, Princess on both sides,
  the manager's `/2` sample): Kai (Marksman) `4 (gunnery (L) skill) + 3 (attacker jumped) + 1 (medium range)`
  vs Dex `6 (gunnery (L) skill) + 1 (attacker walked) + 2 (medium range) + …` in the same bout — medium range
  is +2, halved to +1 for the Sniper only. Five consecutive runs green.
- **Gateway CLI** on the same scenario: the seven options and both pilots' SPAs logged, 8 rounds, result written.
- **Manager → gateway, end to end** (services + local orchestrator, the seed's Kai Vance read from Postgres vs
  the Gladiator premade): `blood_stalker` vs `melee_master, melee_specialist` exported and applied; Tomas Vex's
  kicks hit for **12** (a 55-ton kick is 11, +1 Melee Specialist) while Kai's punch did a plain 6; the result
  was ingested back as a training result. Details in `SPA-EXPORT-S4-REPORT.md`.

## 6. Gates (at each commit)
Manager `typecheck` ✓ `lint` ✓ `test` ✓ (896) `build` ✓. Fork `:megamek:gatewayTest` ✓ (100, cross-play
included). **License wall:** gateway/engine code only in the fork (GPL headers); in the manager only the
generator, the mapping data, the service that feeds it, and tests. The two share only the versioned contract
and generated fixture files.

## 7. Next steps
- **John to ratify the 12 ⚑ calls** (`grep "[app-written — confirm"` in `src/lib/megamek/spas.ts`).
- **Per-weapon gunnery:** add weapon-class Gunnery specialities (Energy / Missile / Ballistic) to the Skills &
  Disciplines module; then `/3` (or an additive `/2` field via a new version) carries `gunneryL/M/B`, which the
  gateway already sets.
- **Focused Fire → Weapon Specialist:** needs the unit's weapon list (from the gateway at load, or a loadout in
  the manager).
- **Commander initiative's command bonus:** a per-pilot crew number for the Officer/Tactics features.
- **Pilot implants (IO)** for the Cyberneticist, **TacOps fatigue** for the wound/exhaustion track, **PSR
  fumbles** for the natural-2 fumble: each an option to turn on plus (for implants) SPA-style exports from the
  `md` group, which `S7PilotSpas` deliberately refuses today.
- **Engine-interactive SPAs** (Blood Stalker's target, Tactical Genius's reroll): surface them in the web client.
- Show a fighter's exported SPAs on the sheet / bout page in the manager (today they're in the scenario
  download and the gateway log).
- Housekeeping: a stray MegaMek server from an earlier session holds ports 2380/8380 (PID 32447).
