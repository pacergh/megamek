# Arena wiring — B1-B2: Boards: the campaign's 20, the 25-arena map, the training pool

Part of the cross-repo arena-wiring run (2026-11-10); the full picture is `ARENA-WIRING-REPORT.md` (fork, and the platform `outputs/`).

## The 25-arena → board map (B1, A1)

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

## Gates and conformance

- **Manager** (final): `typecheck` ✓ `lint` ✓ `test` ✓ **1,192** (114 files, Postgres integration included) `build` ✓.
  **R7 conformance passes** (`tests/conformance.test.ts`, 5) — the bridge fields are unchanged.
- **Fork:** `:megamek:gatewayTest` ✓ (122 tests, cross-play included, the four live bouts at 5 rounds).
  One `CrossPlayTest` timeout seen under load during M1 (a timing flake: it passed alone and in later full runs).
