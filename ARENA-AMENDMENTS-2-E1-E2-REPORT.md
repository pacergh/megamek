# Arena amendments II — E1 + E2 report (fork + manager)

**2026-11-10.** Fork `feature/arena-amendments-2` `056719a5ad` · manager `feature/arena-amendments-2` `71f8176`.

## E1 — four-sided entrances on the 20 generated arenas
- Regenerated (`./gradlew :megamek:generateS7ArenaBoards`): zone **1 west**, **2 east** (2–3 columns, full height —
  unchanged from R3), **3 north**, **4 south** (2 rows, between the west and east bands, so no hex is in two). The
  north/south entrances are named after the east one ("East quay" → "North quay", "South quay"). Layouts, sizes,
  terrain and seeds otherwise untouched; painting an entrance clears only what would block a deploy (buildings,
  water, bridges, magma) on its edge band. **No edge was cut off**: every board has a walking route between every
  two of its four entrances (The Riverside's R3 west landing still carries the west one).
- Defiance keeps its eight zones: the four gates already were 1 W, 2 E, 3 N, 4 S, plus the four pens.
- `s7.arena-boards/3` (= /2 + `northSouthZones`, `ffaZones` [1,2,3,4] on our boards, and each arena's `start`):
  copied byte-identical to the manager.
- **Gateway** (`S7Boards.entry`): a two-sided bout (1v1 or team) takes an opposite pair — **west/east by default**,
  north/south when its sides' `deploy` edges are N and S (the manager's new `MEGAMEK_DUEL_ENTRANCES=north-south`;
  a /1 document stays west/east); a **team bout one entrance a side**; a **free-for-all round all four** (W, E, N, S,
  then again; Defiance its pens, then its gates). A stock board without a rule of its own (a Reaches venue) is
  seated along its map edges the same way.
- **Manager**: `src/lib/megamek/entrances.ts` (`duelEntrances`, `pairEdges`), the generator writes the pair as
  `deploy` edges (an FFA W, E, N, S), `sideZones(…, entrances)` gives the /3 zones (FFA cycles the board's
  `ffaZones`), the briefing reads the start rule. Fixtures regenerated (the FFA samples now W, E, N, S), copied to
  the fork, byte-identical both sides.
- Tests: `S7ArenaBoardsTest` (four edge zones, disjoint, spanning their edges, cross-routes between all six pairs; the
  map's entrances), `S7EntrancesTest` (FFA round four on ours and on a Reaches venue; 2-sided opposite pair, N/S when
  asked); manager `arena-boards`, `arena-briefing`, `megamek-scenario`, `quick-match`, fixture tests.

## E2 — Class-5 main-arena starts per the Player's Book
| main | rule | basis |
|---|---|---|
| Ishiyama | random layout + random starts (R4, unchanged) | Player's Book p.54 |
| Steiner Stadium | **ramps at either end**: side A at the north ramp, side B at the south — zones painted at load round the Coliseum floor's ramp mouths (hexes 1602, 1616), every standable hex within 2 (no wall, no pop-up obstacle) | p.60: "Ramps at either end of the stadium give access to the arena." Which ramp is which end `[app-written — confirm with John]` |
| The Factory | west and east ends | p.49 gives no entry — `[app-written — confirm with John]` |
| Davion Arena | west and east ends (Boreal Reach's long axis) | p.46 gives no entry — `[app-written — confirm with John]` |
| The Jungle | west (by the high ground) and east ends | pp.56–57: 'Mechs ride elevators up from the service bunker; no start given — `[app-written — confirm with John]` |

A team/FFA bout's extra sides take the remaining edges (Steiner: the west wall and the east 'Mech bays). The mains
ignore the north/south duel setting. Tests: `S7EntrancesTest` (Steiner's ramps — zones at the north and south ends,
room for four, standable and legal; FFA north/south ramps then W/E; the other three W/W/E/E, flagged; not moved by
N/S); manager `arena-boards` (each main's rule, cite, flag) and `arena-briefing`.

## Gates
Fork `:megamek:gatewayTest` **138 tests, 0 failures** (cross-play included; `S7SpaLiveTest` flaked twice on Princess's
dice mid-run, then passed alone twice and in the full run — it plays a stock-board W/E duel E1 doesn't touch).
Manager typecheck ✓ lint ✓ test ✓ 1,230 build ✓.
