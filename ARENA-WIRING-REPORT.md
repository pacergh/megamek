# MegaMek arena-wiring — final report

**Cross-repo run, 2026-11-10.** Fork `feature/arena-wiring` (from `feature/spa-export`) · manager
`feature/arena-wiring` (from `feature/economy-v2`). One commit per milestone in the repo it touched; nothing
pushed. License wall held: gateway/engine code only in the fork (GPL headers); in the manager only the scenario
generator, mapping/arena data, config, services/UI and tests. The two share only versioned JSON (contracts,
fixtures, the generated board maps) — byte-identity tests on both sides.

| milestone | fork | manager |
|---|---|---|
| **M1** `s7.scenario-input/3` + `s7.bout-result/2` | `e113e8cd22` | `6a2431a` |
| **B1+B2** 20 arena boards, the 25-arena map, the training pool | `fb2321f6ac` | (A1 commit) |
| **A1** arena ↔ board wiring, zones | `de1a8e13b3` | `76eef52` |
| **T1** team seating, four live bouts | `0f477dade6` | `8d4b088` (fixtures) |
| **A2** manager launches team/FFA bouts | — | `2cb9d65` |
| **Q1** Quick Match live + team/FFA Quick Match | — | `7e96c1a` |
| **C2** NPC death only from MegaMek | — | `f51be2a` |
| **S1** BattleMech Training Simulators | — | `6c6de12` |
| **C1** economy-v2 flags retired | — | `f3f22ba` |
| this report | (last fork commit) | — |

## 1. The contract delta (M1)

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

## 2. The 25-arena → board map (B1, A1)

| district | class | arena | board | size | zones (A / B · FFA) | source |
|---|---|---|---|---|---|---|
| cathay | 5 | The Jungle | `solaris/30x17 TheJungle.board` | 30×17 | map edges | stock (canonical) |
| cathay | 3 | The Celestial | `Solaris VII Arenas/26x21 The Celestial.board` | 26×21 | 1 / 2 | ours (generated) ⚑ |
| cathay | 2 | The Ceres Bowl | `Solaris VII Arenas/22x19 The Ceres Bowl.board` | 22×19 | 1 / 2 | ours (generated) ⚑ |
| cathay | 1 | The Piers | `Solaris VII Arenas/16x17 The Piers.board` | 16×17 | 1 / 2 | ours (generated) ⚑ |
| cathay | 4 | The Labyrinth | `Solaris VII Arenas/30x21 The Labyrinth.board` | 30×21 | 1 / 2 | ours (generated) ⚑ |
| blackhills | 5 | Davion Arena | `solaris/26x12 BorealReach.board` | 26×12 | map edges | stock (canonical) |
| blackhills | 3 | Achernar Yards | `Solaris VII Arenas/26x21 Achernar Yards.board` | 26×21 | 1 / 2 | ours (generated) ⚑ |
| blackhills | 1 | The Highmount | `Solaris VII Arenas/16x17 The Highmount.board` | 16×17 | 1 / 2 | ours (generated) ⚑ |
| blackhills | 2 | The Sortek | `Solaris VII Arenas/22x19 The Sortek.board` | 22×19 | 1 / 2 | ours (generated) ⚑ |
| blackhills | 4 | Guzman Grounds | `Solaris VII Arenas/30x21 Guzman Grounds.board` | 30×21 | 1 / 2 | ours (generated) ⚑ |
| kobe | 5 | Ishiyama | 4 `solaris/` Ishiyama tiles, 2×2 (`NESW01/07/14/22`) | 20×20 | map edges | stock (canonical) ⚑ |
| kobe | 4 | The White Lotus | `Solaris VII Arenas/30x21 The White Lotus.board` | 30×21 | 1 / 2 | ours (generated) ⚑ |
| kobe | 1 | The Warren | `Solaris VII Arenas/16x17 The Warren.board` | 16×17 | 1 / 2 | ours (generated) ⚑ |
| kobe | 3 | Luthien Hall | `Solaris VII Arenas/26x21 Luthien Hall.board` | 26×21 | 1 / 2 | ours (generated) ⚑ |
| kobe | 2 | The Shrine Grounds | `Solaris VII Arenas/22x19 The Shrine Grounds.board` | 22×19 | 1 / 2 | ours (generated) ⚑ |
| montenegro | 5 | The Factory | `solaris/24x21 TheFactory.board` | 24×21 | map edges | stock (canonical) |
| montenegro | 3 | The Irian | `Solaris VII Arenas/26x21 The Irian.board` | 26×21 | 1 / 2 | ours (generated) ⚑ |
| montenegro | 2 | The Allman Pit | `Solaris VII Arenas/22x19 The Allman Pit.board` | 22×19 | 1 / 2 | ours (generated) ⚑ |
| montenegro | 1 | The Docklands | `Solaris VII Arenas/16x17 The Docklands.board` | 16×17 | 1 / 2 | ours (generated) ⚑ |
| montenegro | 4 | The Scrapworks | `Solaris VII Arenas/30x21 The Scrapworks.board` | 30×21 | 1 / 2 | ours (generated) ⚑ |
| silesia | 5 | Steiner Stadium | `Solaris VII Maps/30x17 Coliseum.board` | 30×17 | map edges | stock (canonical) |
| silesia | 2 | The Black Thorne | `Solaris VII Arenas/22x19 The Black Thorne.board` | 22×19 | 1 / 2 | ours (generated) ⚑ |
| silesia | 1 | Shieldhall | `Solaris VII Arenas/16x17 Shieldhall.board` | 16×17 | 1 / 2 | ours (generated) ⚑ |
| silesia | 3 | The Riverside | `Solaris VII Arenas/26x21 The Riverside.board` | 26×21 | 1 / 2 | ours (generated) ⚑ |
| silesia | 4 · multi | Defiance Arena | `Solaris VII Arenas/36x25 Defiance Arena.board` | 36×25 | 1 / 2 · pens 5,8,6,7,1,2,3,4 | ours (generated) ⚑ |

⚑ = `[app-written — confirm with John]`: every generated board (size, terrain mix, zones, seed) and the choice of
the four Ishiyama tiles. The five mains keep their canonical stock boards; Davion Arena is the pack's Davion
arena (Boreal Reach); Steiner Stadium the 30×17 Coliseum (the larger main that fits). The Reaches venues keep
their stock boards (Hartford Gardens, the Scrapyard, The Pool, The Mud Pit, King of the Hill).

**Our 20 boards** (`megamek/gateway/boards/Solaris VII Arenas/`, drawn by `S7ArenaBoards` through the engine's own
`Board`): sized by class — **C1 16×17, C2 22×19, C3 26×21, C4 30×21, Defiance 36×25** — and painted to the theme
(The Piers: deep channels between pontoon platforms with houseboat roofs, plank bridges; The Highmount: tiers at
0/3/6 with one-level switchback ramps; Shieldhall: a lake, wooded islets, the raised terrace, causeways and long
footbridges; The Scrapworks: rough and rubble, slag heaps, magma pools, fuel tanks; Defiance: a sectioned
coliseum with eight zones…). Every board paints zone 1 north / zone 2 south; Defiance adds west/east gates and
four corner pens (an FFA takes 5, 8, 6, 7, 1, 2, 3, 4). Tests: every board valid, the class's size, every zone
standable, **a walking route from zone 1 to zone 2 on every board** (Class 1 boards also need ≥ 10 jump
features). Re-cut: `./gradlew :megamek:generateS7ArenaBoards` (`--ascii` previews), or hand-edit and mark the
header `# s7-hand-edited:` (kept). `arena-boards.json` is the map the manager reads (copied verbatim to
`src/lib/megamek/data/`).

**The training pool (B2)** — `training-maps.json`, 38 maps: the whole VictorMorson *Solaris Arena* set (16: The
Maze ×2, Labyrinth, The Pit ×2, King Of The Hill, Swamp Fever, Hotter Than Hell, Piranha Island ×2, Battlespire,
Racetrack, Suburbia, Uphill Battle, Gridlock, Jailbreak) and the `solaris/` leftovers (the twenty 15×15 Colosseum
variants, Chaos Mode, 14×14 Boreal Reach, The Factory abridged), each with size and a terrain blurb derived from the
board. The Ishiyama tiles stay out (tiles, not maps). No stock file changed; the server dist now ships our pack and
the VictorMorson set.

**Wiring (A1):** fork `S7Boards` loads a `/3` document's board (or assembles its tiles) in place of the scenario's
map and starts every player of a zoned side in that zone. Manager: every roster arena carries its board; a bout
at a roster arena plays on that arena's board whatever the map field says (a Reaches venue keeps its own); a
Quick Match carries its arena's board; the Coliseum fallback is gone.

## 3. Live bouts (T1) — real dedicated server, Princess on every combatant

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

## 4. The manager launches team / FFA bouts (A2)

`src/lib/megamek/format-launch.ts`: a non-1v1 card → `/3` (entries in the order they joined; the arena's board and
zones), launched through the existing orchestrator; its `bout-result/2` is checked against the card (same
combatants, same sides) and settled through **format-service's `settleFormatResult`** — the GM's form and MegaMek
now share one path (`resultSource: "megamek"`): per-combatant purse shares and the 4v4 gate premium, wounds on the
Wound track via `woundsFromPilotHits` (the §9 bridge inputs only), B3's routine work and claims, standings. FFA
places from the engine: its winner 1st, then by how long each lasted, then what was left of the 'Mech ⚑. One
dispatcher per action (launch, download, import, the gateway endpoint); the "only a 1v1 launches" restriction is
gone; a card is fixed while its server runs. **Round-trip tests (Postgres):** a 2v2 and an FFA at Defiance —
generate `/3` (zones 1/2; pens 5/8/6) → stub gateway → `/2` → settle (a finish, the team win, the places and
points, the session closed); a result for a different card refused.

## 5. Quick Match live (Q1)

A Quick Match plays on its arena's real board; a **team / FFA Quick Match** (`/3`) puts up to four of your 'Mechs
(you fly the first, the other premades Princess-flown) against up to four NPCs, or you against 2–11 NPCs in a
melee, every 'Mech under the arena's ceiling, each side in the arena's zone. **Live:** a 2v2 at Defiance Arena
launched through the local orchestrator and the packaged gateway (a Java Princess client in the human seat):
side A — Dag Reeve (Atlas) and wingman Mira Kallwon (Marauder) — won by destruction in round 8 against two Arena
MechWarriors (Warhammer, Archer); `s7.bout-result/2` with kills 1/1, one opponent ejected (out round 5), one
killed in the cockpit (out round 8). Nothing persisted.

## 6. BattleMech Training Simulators (S1)

Design doc §13: a stable facility in three tiers, **Standard · Advanced · Premium** (150,000 / 400,000 / 900,000
⚑; an upgrade pays the difference), installed from the purse by the GM or the stable's runner. A live sim: a
character on the stable in one of its 'Mechs, on a **training-pool map chosen or random**, against Princess-flown
NPCs or a chosen campaign fighter, with optional Princess stablemate wingmen — `/2` for a 1v1, `/3` for a team
sim. **The reported live result is the only trigger** of the grant: **+1 / +2 / +3 TP** by tier ⚑, at most **3 TP a
character a clock week** from simulators ⚑; logged in the character's training log. A paper practice closes the
run and grants nothing. Policy `canRunSimulator` (the GM, the runner, the roster) + guard `requireSimulatorRunner`
(a player only with their own character). Tests: a live sim grants once; paper none; chosen and random maps from
the pool; upgrading raises the grant; the cap and its weekly reset; a `/3` team sim; the policy.
**Live:** Advanced pods, the pod's random pick **Colosseum 14** (`solaris/15x15 Colosseum14`), a 1v1 vs a Princess
Arena MechWarrior through the packaged gateway: won by ejection in 14 rounds; the gateway POSTed the signed result
to the dev server, which granted **+2 TP** and wrote the training-log line (throwaway campaign, deleted).

## 7. The flag-retirement ledger (C1)

| # | the call, now `[canon — confirmed 2026-11-10]` | where (file:line) |
|---|---|---|
| 1 | **4v4 gate premium +25 %** of the base win purse × level, to every combatant | `src/lib/formats.ts:59` |
| 2 | **FFA scoring** — 1st = win (3, +1 finish), 2nd = 1, the rest 0; purse: 1st the win purse, the rest show money | `src/lib/formats.ts:70` |
| 3 | FFA size 3–12; a handicap's sides differ; a relay 2–4 a side, evenly | `src/lib/formats.ts:44` |
| 4 | **Operating costs scale ×ladder** (L1 rent ×60, ECONOMY-LORE §1's call) | `docs/ECONOMY-LORE.md:37`, `src/lib/stable-budget.ts:24` |
| 5 | The appearance fees per level (Reaches 0 … L1 3,000) | `docs/ECONOMY-LORE.md:298–303` (6 rows) |
| 6 | Legacy budget techs → Tech + Astech pairs, General admin, all Regular (the mapping) | `src/lib/stable-budget.ts:115` |
| 7 | **Segment loss 10 % (blown off) / 15 % (destroyed)** of the chassis cost | `src/lib/catastrophic.ts:79` |
| 8 | Default insurance cover 50 % when the contract took a risk-insurance cut | `src/lib/catastrophic.ts:105` |
| 9 | **Takeover reputation premium** (Notorious −10 % … Legendary +30 % of 'Mech value) | `src/lib/takeover.ts:22` |
| 10 | **The 30-day recurring month** | `src/lib/recurring.ts:21` |
| 11 | **Hire skill bands** (Green 5/6 · Regular 4/5 · Veteran 3/4 · Elite 2/3) | `src/lib/stable-roster.ts:34` |
| 12 | The set rotation (sets of four, ≈3 bouts a set a week) | `src/lib/stable-roster.ts:68` |
| 13 | Roster-scaled service hands (one per set of four) | `src/lib/stable-roster.ts:92` |
| 14 | NPC bouts' venues rotate through the level's arenas | `src/lib/npc-bout-service.ts:77` |
| 15 | NPC bouts' opponents from the same level's canon stables | `src/lib/npc-bout-service.ts:86` |
| 16 | An unnamed hire's name from a random origin's name table | `src/lib/npc-bout-service.ts:287` |
| 17 | A bay works one 8-hour shift (480 min) a day | `src/lib/repair.ts:104` |
| 18 | "Extra crew" = any tech beyond the first / astech beyond the pairs | `src/lib/repair.ts:122` |
| 19 | A Veteran or Elite crew tech counts as Tech 4+ (jury-rig) | `src/lib/repair-service.ts:258` |
| 20 | Auto-resolve retries a failed repair up to twice | `src/lib/repair-service.ts:329` |
| 21 | Medbay care: a basic bay clears +1 wound, a MID +2, one charge a Heal | `src/lib/medibay.ts:28` |
| 22 | The book's typos read as MegaMek names (Coimmando = Commando …) | `src/lib/parts.ts:73` |
| 23 | The condition-value curve (linear from the 15 % wreck floor) | `src/lib/parts.ts:112` |
| 24 | Used-stock condition mix / better yards (commerce) | `src/lib/commerce.ts:43`, `:53` |
| 25 | The finish derivation from a result | `src/lib/season-end.ts:26` |
| 26 | The playoff bracket: higher seed +1, winning ties | `src/lib/season-end.ts:37` |
| 27 | 40 % of simulated wins are finishes | `src/lib/stable-league.ts:104` |
| 28 | A roster arena's contract bands start from its district main's | `src/lib/arena-contracts.ts:9`, `:42` |
| 29 | The arenas' terrain/hazard tags (the themes were already canon) | `src/lib/arenas.ts:68` |
| 30 | One live Quick Match per user | `src/lib/megamek/quick-match.ts:28` |
| 31 | The Quick Match opponent's default 'Mech per class (Jenner / Wolverine / Marauder / Atlas) | `src/lib/quick-match.ts:33` |
| 32 | The Quick Match player flies a premade | `src/lib/quick-match.ts:110` |

40 flagged lines in 19 files (rows 4, 5, 24 and 28 cover several lines). Already gone with their code, so
not "retired": the **F3 NPC death roll** (deleted in C2) and the **Coliseum fallback board / Defiance Arena's
Coliseum hint** (replaced by the real boards in A1). `git blame` confirms no flag authored on
`feature/economy-v2` remains open.

## 8. The NPC-death change (C2)

John rejected F3's random death roll. **Deleted:** `NPC_DEATH_CHANCE` / `rollNpcDeath`; a paper-resolved stablemate
bout never kills. **Kept, re-triggered:** the death machinery is `releaseFallenStablemate` (clear the stable, open
the roster place, log the `npc_bout` death), run **only from a MegaMek-reported result** — a 1v1's `/1` or a team/FFA
bout's `/2`, source `megamek`, for an NPC stablemate the ingest left dead (the existing lethal-hit rule; sheeted PCs
stay protected). `docs/economy-arena-design.md` §11 carries the confirmed text. Tests: a session close with every
carded bout a forced loss by a finish kills nobody; a MegaMek result killing a sheetless stablemate frees the slot
and logs the death.

## 9. Gates and conformance

- **Manager** (final): `typecheck` ✓ `lint` ✓ `test` ✓ **1,192** (114 files, Postgres integration included) `build` ✓.
  **R7 conformance passes** (`tests/conformance.test.ts`, 5) — the bridge fields are unchanged.
- **Fork:** `:megamek:gatewayTest` ✓ (122 tests, cross-play included, the four live bouts at 5 rounds).
  One `CrossPlayTest` timeout seen under load during M1 (a timing flake: it passed alone and in later full runs).

## 10. Open for John

- Ratify the ⚑ calls: the 20 boards (sizes, terrain, zones, seeds), the Ishiyama tiles, FFA placings from an engine
  result, the team Quick Match sizes, and the simulator prices / grants / weekly cap / line-up limits.
- Higher-resolution maps for the 20: replace a file and mark it `s7-hand-edited`; keep zones 1/2 (Defiance 1–8).
- A team sim / team Quick Match human player currently takes one seat; the others are Princess (wingmen).
