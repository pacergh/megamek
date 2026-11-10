# MegaMek arena amendments II — final report

**Cross-repo run, 2026-11-10.** Fork `feature/arena-amendments-2` (from `feature/multiplayer-seating`) · manager
`feature/arena-amendments-2` (from `feature/multiplayer-seating`). One commit per milestone in the repo it touched;
nothing pushed. License wall held: gateway/engine code only in the fork (GPL headers); in the manager only
launch/seat/selector/UI/config/tests. The two share only versioned JSON (`s7.arena-boards/3`, `s7.seat-start/1`, the
scenario and seat samples) — byte-identity tests on both sides.

| milestone | fork | manager |
|---|---|---|
| **E1** four-sided entrances on the 20 generated arenas | `056719a5ad` (with E2) | `71f8176` (with E2) |
| **E2** Class-5 main-arena starts per the Player's Book | `056719a5ad` | `71f8176` |
| **E3** MechWarrior selector | — | `474570a` |
| **E4** 5-minute window + GM "Start now" | `666cb92c79` | `ea0dd10` |
| **E5** tileset PNG renders of the 25 boards | `5c628b9f17` | — |
| **R** ratifications | (seat grace comment in `666cb92c79`) | in `474570a`, `ea0dd10`, `ad3ff94` |
| milestone reports | E1–E2 `88a4e3c6bb`; E4–E5 + this report (last commit) | E3 `6f520c8` |

## 1. E1 — four-sided entrances (regenerated) and the updated arena → board map

**Regenerated** with `./gradlew :megamek:generateS7ArenaBoards`. Every generated board now paints **zone 1 west** and
**zone 2 east** (2–3 columns, full height — R3's bands, unchanged) plus **zone 3 north** and **zone 4 south** (2 rows,
between the west and east bands, so no hex is in two zones). North and south are named after the east entrance
("East quay" → "North quay" / "South quay"). Layouts, sizes, terrain and seeds are otherwise untouched; painting an
entrance only clears what would block a deploy on its edge band (a building, water, a bridge, magma) to pavement.
**No edge was cut off**: the test walks a route between every pair of the four entrances on every board (all 20
pass; The Riverside's R3 west landing still carries its west entrance). **Defiance** already had its four gates as
1 W / 2 E / 3 N / 4 S plus four corner pens; kept.

**How the gateway assigns sides** (`S7Boards.entry`, any contract version):
- a zone the side names (a /3 document) wins when the board has it;
- **two sides** (a 1v1 or a team bout — one entrance a side): an **opposite pair**, **west/east by default**, or
  **north/south** when the bout's sides name the N and S edges in `deploy` — the manager's new
  `MEGAMEK_DUEL_ENTRANCES=north-south` (a /1 document predates entrances and stays west/east);
- a **free-for-all goes round all four** — W, E, N, S, then again (Defiance: its pens, then its gates);
- a stock board with no rule of its own (a Reaches venue, a training map) is seated along its map edges the same way;
- the mains by their own rules (E2).

`s7.arena-boards/3` = /2 + `northSouthZones` ([3, 4] on our boards), `ffaZones` [1, 2, 3, 4] on our boards, and each
arena's `start` (rule, entrances in side order, briefing note, book cite, flag). The manager reads it
(`src/lib/arena-boards.ts`, `sideZones(…, entrances)`) and its briefing shows the pair and the melee order.

**The arena → board map after E1/E2:**

| district | class | arena | board | size | start rule · entrances in side order |
|---|---|---|---|---|---|
| cathay | 5 | The Jungle | `solaris/30x17 TheJungle.board` | 30×17 | **ends** · West end, East end, North edge, South edge |
| cathay | 3 | The Celestial | `Solaris VII Arenas/26x21 The Celestial.board` | 26×21 | **entrances** · West steps (zone 1), East steps (zone 2), North steps (zone 3), South steps (zone 4) |
| cathay | 2 | The Ceres Bowl | `Solaris VII Arenas/22x19 The Ceres Bowl.board` | 22×19 | **entrances** · West stand (zone 1), East stand (zone 2), North stand (zone 3), South stand (zone 4) |
| cathay | 1 | The Piers | `Solaris VII Arenas/16x17 The Piers.board` | 16×17 | **entrances** · West quay (zone 1), East quay (zone 2), North quay (zone 3), South quay (zone 4) |
| cathay | 4 | The Labyrinth | `Solaris VII Arenas/30x21 The Labyrinth.board` | 30×21 | **entrances** · West gate (zone 1), East gate (zone 2), North gate (zone 3), South gate (zone 4) |
| blackhills | 5 | Davion Arena | `solaris/26x12 BorealReach.board` | 26×12 | **ends** · West end, East end, North edge, South edge |
| blackhills | 3 | Achernar Yards | `Solaris VII Arenas/26x21 Achernar Yards.board` | 26×21 | **entrances** · West hardstand (zone 1), East hardstand (zone 2), North hardstand (zone 3), South hardstand (zone 4) |
| blackhills | 1 | The Highmount | `Solaris VII Arenas/16x17 The Highmount.board` | 16×17 | **entrances** · West ridge (zone 1), East ridge (zone 2), North ridge (zone 3), South ridge (zone 4) |
| blackhills | 2 | The Sortek | `Solaris VII Arenas/22x19 The Sortek.board` | 22×19 | **entrances** · West plaza (zone 1), East plaza (zone 2), North plaza (zone 3), South plaza (zone 4) |
| blackhills | 4 | Guzman Grounds | `Solaris VII Arenas/30x21 Guzman Grounds.board` | 30×21 | **entrances** · West shanties (zone 1), East shanties (zone 2), North shanties (zone 3), South shanties (zone 4) |
| kobe | 5 | Ishiyama | `Ishiyama tiles, 2×2 (drawn per bout)` | 20×20 | **random** · random starts; tiles drawn per bout |
| kobe | 4 | The White Lotus | `Solaris VII Arenas/30x21 The White Lotus.board` | 30×21 | **entrances** · West gate (zone 1), East gate (zone 2), North gate (zone 3), South gate (zone 4) |
| kobe | 1 | The Warren | `Solaris VII Arenas/16x17 The Warren.board` | 16×17 | **entrances** · West alleys (zone 1), East alleys (zone 2), North alleys (zone 3), South alleys (zone 4) |
| kobe | 3 | Luthien Hall | `Solaris VII Arenas/26x21 Luthien Hall.board` | 26×21 | **entrances** · West avenue (zone 1), East avenue (zone 2), North avenue (zone 3), South avenue (zone 4) |
| kobe | 2 | The Shrine Grounds | `Solaris VII Arenas/22x19 The Shrine Grounds.board` | 22×19 | **entrances** · West courtyard (zone 1), East courtyard (zone 2), North courtyard (zone 3), South courtyard (zone 4) |
| montenegro | 5 | The Factory | `solaris/24x21 TheFactory.board` | 24×21 | **ends** · West end, East end, North edge, South edge |
| montenegro | 3 | The Irian | `Solaris VII Arenas/26x21 The Irian.board` | 26×21 | **entrances** · West approach (zone 1), East approach (zone 2), North approach (zone 3), South approach (zone 4) |
| montenegro | 2 | The Allman Pit | `Solaris VII Arenas/22x19 The Allman Pit.board` | 22×19 | **entrances** · West end (zone 1), East end (zone 2), North end (zone 3), South end (zone 4) |
| montenegro | 1 | The Docklands | `Solaris VII Arenas/16x17 The Docklands.board` | 16×17 | **entrances** · West wharf (zone 1), East wharf (zone 2), North wharf (zone 3), South wharf (zone 4) |
| montenegro | 4 | The Scrapworks | `Solaris VII Arenas/30x21 The Scrapworks.board` | 30×21 | **entrances** · West spoil (zone 1), East spoil (zone 2), North spoil (zone 3), South spoil (zone 4) |
| silesia | 5 | Steiner Stadium | `Solaris VII Maps/30x17 Coliseum.board` | 30×17 | **ramps** · North ramp, South ramp, West wall, East 'Mech bays |
| silesia | 2 | The Black Thorne | `Solaris VII Arenas/22x19 The Black Thorne.board` | 22×19 | **entrances** · West embankment (zone 1), East embankment (zone 2), North embankment (zone 3), South embankment (zone 4) |
| silesia | 1 | Shieldhall | `Solaris VII Arenas/16x17 Shieldhall.board` | 16×17 | **entrances** · West lawn (zone 1), East lawn (zone 2), North lawn (zone 3), South lawn (zone 4) |
| silesia | 3 | The Riverside | `Solaris VII Arenas/26x21 The Riverside.board` | 26×21 | **entrances** · West landing (zone 1), East promenade (zone 2), North promenade (zone 3), South promenade (zone 4) |
| silesia | 4 · multi | Defiance Arena | `Solaris VII Arenas/36x25 Defiance Arena.board` | 36×25 | **entrances** · Northwest pen (zone 5), Southeast pen (zone 8), Northeast pen (zone 6), Southwest pen (zone 7), West gate (zone 1), East gate (zone 2), North gate (zone 3), South gate (zone 4) |

## 2. E2 — the Class-5 mains start per the Player's Book

The mains don't use the four-sided scheme (`S7ArenaBoards.MAIN_STARTS`; the gateway seats them by it):

| main | start | basis / flag |
|---|---|---|
| **Ishiyama** | random layout of its cavern tiles per bout + random start per combatant (R4, unchanged) | Player's Book p.54 — `[canon — confirmed 2026-11-10]` |
| **Steiner Stadium** | **by the ramps at either end**: side A at the **north ramp**, side B at the **south ramp** — zones painted at load round the Coliseum floor's ramp mouths (hexes **1602** and **1616**): every hex within 2 a 'Mech can start on (no wall, no pop-up obstacle). A melee's 3rd/4th sides take the west wall and the east 'Mech bays. | Player's Book **p.60**: "Ramps at either end of the stadium give access to the arena." On the stock board the sand floor's two ramps up from the 'Mech bays open at its north and south ends; which ramp is which end is `[app-written — confirm with John]` |
| **The Factory** | west and east ends (extra sides north, south) | p.49 gives no entry — `[app-written — confirm with John]` |
| **Davion Arena** | west and east ends of Boreal Reach (its long axis) | p.46 gives no entry — `[app-written — confirm with John]` |
| **The Jungle** | west (by the high ground) and east ends | pp.56–57: 'Mechs ride elevators up from the service bunker into the arena; no start given — `[app-written — confirm with John]` |

The north/south duel setting doesn't move a main. Each rule's text, cite and flag travel in the board map and show
on the battle-planning briefing. Tests (`S7EntrancesTest`): Steiner's two ramp zones sit at the north and south ends,
hold a side of four, are standable and legal; a melee there goes north ramp, south ramp, west, east; Factory, Jungle
and Davion Arena deploy W/W/E/E and stay so under N/S; Ishiyama unchanged.

## 3. E3 — the MechWarrior selector (manager)

On the bout page and each scheduled simulator run, the holder of a seat gets a **MechWarrior** picker: every fighter
they control — each of their player characters (oldest first) and each fighter of a stable they run — as *name
(class level) · the seat's 'Mech*. **Bring** makes the chosen fighter take the seat's place in the line-up (a 1v1's
A/B, a card's entry and lead, a sim's character / wingman / campaign opponent) **in the seat's 'Mech**, so the
scenario-input carries its pilot line (and SPAs), and the result, wounds and training points are its own. The GM or
the seat's stable runner may choose for the holder; nobody else. Unchosen, a holder brings the seat's own fighter
when they may fly it, else their **primary character** (first-created, still fighting)
`[app-written — confirm with John]`. Rules a brought fighter meets: still fighting, not already in the line-up, and
**on the ladder of the seat's own stable** (and, for an individual format, in the bout's division)
`[app-written — confirm with John]`; a simulator takes any fighter the holder controls. Policy otherwise unchanged:
the GM any side, a player only fighters they control (`canHoldSeat`, now ratified). Tests: pure rules; Postgres — two
characters + a stable, any of them for a sim seat; the launched input (`StubOrchestrator`) carries the brought pilot;
refused for a fighter they don't control and for a non-holder; the ladder's stable rule; the primary-character
default. Seen rendered on the dev server: a ladder seat offered Ash and Alpha Mate (not the stable-less Aster); the
same player's sim seat offered all three.

## 4. E4 — the five-minute window and "Start now"

- **Default join window: 5 minutes** (`DEFAULT_JOIN_DEADLINE_SECONDS` 300; `MEGAMEK_JOIN_DEADLINE_SECONDS` still
  overrides). Seat grace 2 minutes, unchanged.
- **Start now**: in the live **Participants** panel (bout page and simulator runs), for the GM or the runner of a
  stable with a combatant in it, while the window is open (`canStartGameNow` / `requireGameStarter`). The manager
  writes **`s7.seat-start/1`** (`{contract, boutId, requestedAt}`, `seat-start.json` beside the seat-request,
  atomically; the local orchestrator finds the bout's work dir from its id, from any process). The gateway's seat
  fallback polls for it every 500 ms and passes the deadline at once: **Princess takes every seat still unclaimed;
  seats already held stay human**; afterwards a seat given back goes to Princess as after any deadline. The session's
  join deadline becomes the press time and the log says "The game was started now". A start for another bout, a
  half-written file, or a stale one from an earlier launch never counts.
- Tests: fork `S7StartNowLiveTest` (live seated 2v2 with the 5-minute window; Kai holds, Dex never comes; Start now →
  Princess takes Dex's seat within seconds, Kai's stays his, every combatant flown; another bout's start ignored) and
  `S7SeatsTest` (the reader, the manager's sample); the existing `S7SeatTokensLiveTest` still covers the auto-fill at
  the deadline when nobody presses it. Manager: the defaults, the sample (byte-identical), the local orchestrator's
  file, and Postgres (the 5-minute deadline at launch, who may press, the gateway told once, the session and log,
  refusals after).
- **Live, through the manager** (dev server + the rebuilt gateway dist, real MegaMek): a seated 1v1 at The Sortek
  launched from the bout page at 19:38:10 with its window to 19:43 (the gateway logged "join deadline 300 s" and
  seated side A through the **west entrance, zone 1, 57 hexes**, side B through the east). Alice held her seat from
  her join link; Bob stayed away. The GM pressed **Start now** at 19:38:26; the gateway logged "Start now: Princess
  takes every unclaimed seat…" and "Princess flies seat Bravo: Bram (the bout was started now)" within a second, and
  left Alice's seat hers. The button then disappeared; the server stopped cleanly.

## 5. E5 — tileset renders of the 25 boards

**Command:** `./gradlew :megamek:renderS7ArenaBoards` (headless; `-PrenderArgs="--width N <arena keys>"` optional)
→ `megamek/build/s7-arena-renders/<arena key>.png` + `manifest.json`. **Copied to**
`solaris-vii-platform-project/outputs/_arena_tiles/` (25 PNGs + `manifest.json`, 23 MB). Each is drawn by MegaMek's
own board view (`BoardView.getEntireBoardImage`, units left out) with the stock tileset (saxarba), at the largest of
the view's zoom steps that fits 1,400 px wide. Two headless accommodations, neither changing how a hex is drawn: the
view's panel is an off-screen one (a never-shown component's `createImage` is null without a display) and tiles are
decoded with ImageIO (MegaMek's Toolkit loader never completes headless — the first attempt rendered every hex as
MegaMek's red-cross placeholder). `S7BoardRendersTest` guards both. Ishiyama is **one sample layout** — each bout
assembles its own. Deployment zones aren't drawn (the PDF's schematic carries them).

| arena | class | board | hexes | PNG | pixels |
|---|---|---|---|---|---|
| The Jungle | 5 | solaris/30x17 TheJungle.board | 30x17 | `jungle.png` | 1274x840 |
| The Celestial | 3 | Solaris VII Arenas/26x21 The Celestial.board | 26x21 | `celestial.png` | 1290x1204 |
| The Ceres Bowl | 2 | Solaris VII Arenas/22x19 The Ceres Bowl.board | 22x19 | `ceres-bowl.png` | 1250x1248 |
| The Piers | 1 | Solaris VII Arenas/16x17 The Piers.board | 16x17 | `piers.png` | 1029x1260 |
| The Labyrinth | 4 | Solaris VII Arenas/30x21 The Labyrinth.board | 30x21 | `labyrinth.png` | 1274x1032 |
| Davion Arena | 5 | solaris/26x12 BorealReach.board | 26x12 | `davion-arena.png` | 1290x700 |
| Achernar Yards | 3 | Solaris VII Arenas/26x21 Achernar Yards.board | 26x21 | `achernar-yards.png` | 1290x1204 |
| The Highmount | 1 | Solaris VII Arenas/16x17 The Highmount.board | 16x17 | `highmount.png` | 1029x1260 |
| The Sortek | 2 | Solaris VII Arenas/22x19 The Sortek.board | 22x19 | `sortek.png` | 1250x1248 |
| Guzman Grounds | 4 | Solaris VII Arenas/30x21 Guzman Grounds.board | 30x21 | `guzman-grounds.png` | 1274x1032 |
| Ishiyama | 5 | sample layout of the Ishiyama tiles (drawn per bout) | 20x20 | `ishiyama.png` | 1281x1476 |
| The White Lotus | 4 | Solaris VII Arenas/30x21 The White Lotus.board | 30x21 | `white-lotus.png` | 1274x1032 |
| The Warren | 1 | Solaris VII Arenas/16x17 The Warren.board | 16x17 | `warren.png` | 1029x1260 |
| Luthien Hall | 3 | Solaris VII Arenas/26x21 Luthien Hall.board | 26x21 | `luthien-hall.png` | 1290x1204 |
| The Shrine Grounds | 2 | Solaris VII Arenas/22x19 The Shrine Grounds.board | 22x19 | `shrine-grounds.png` | 1250x1248 |
| The Factory | 5 | solaris/24x21 TheFactory.board | 24x21 | `factory.png` | 1362x1376 |
| The Irian | 3 | Solaris VII Arenas/26x21 The Irian.board | 26x21 | `irian.png` | 1290x1204 |
| The Allman Pit | 2 | Solaris VII Arenas/22x19 The Allman Pit.board | 22x19 | `allman-pit.png` | 1250x1248 |
| The Docklands | 1 | Solaris VII Arenas/16x17 The Docklands.board | 16x17 | `docklands.png` | 1029x1260 |
| The Scrapworks | 4 | Solaris VII Arenas/30x21 The Scrapworks.board | 30x21 | `scrapworks.png` | 1274x1032 |
| Steiner Stadium | 5 | Solaris VII Maps/30x17 Coliseum.board | 30x17 | `steiner-stadium.png` | 1274x840 |
| The Black Thorne | 2 | Solaris VII Arenas/22x19 The Black Thorne.board | 22x19 | `black-thorne.png` | 1250x1248 |
| Shieldhall | 1 | Solaris VII Arenas/16x17 Shieldhall.board | 16x17 | `shieldhall.png` | 1029x1260 |
| The Riverside | 3 | Solaris VII Arenas/26x21 The Riverside.board | 26x21 | `riverside.png` | 1290x1204 |
| Defiance Arena | 4 | Solaris VII Arenas/36x25 Defiance Arena.board | 36x25 | `defiance-arena.png` | 1344x1096 |

## 6. R — the ratification ledger

| call | now | where |
|---|---|---|
| `canHoldSeat` = a player controls their own PCs + fighters of a stable they run (E3) | `[canon — confirmed 2026-11-10]` | manager `src/lib/policy.ts` (`canHoldSeat`), design doc §10 "Seats on MegaMek" |
| Join window default **5 min** (was 15) | `[canon — confirmed 2026-11-10]` | manager `src/lib/megamek/seats.ts` (`DEFAULT_JOIN_DEADLINE_SECONDS`), `.env.example`, design doc |
| Seat grace **2 min** | `[canon — confirmed 2026-11-10]` | fork `SeatManager.DEFAULT_GRACE_MILLIS`, `GatewayMain` usage; manager `SEAT_GRACE_SECONDS` |
| The Reaches venues' terrain/hazard tags and jump-vs-ground notes | **left flagged** `[app-written — confirm with John]` | manager `src/lib/arena-briefing.ts` |

New calls this run, flagged for John: Steiner Stadium's which-ramp-is-which-end; The Factory / Davion Arena / The
Jungle at their west and east ends; the primary character (first-created, still fighting); a ladder seat taking
only a fighter of its own stable.

## 7. R7 conformance and the gates

- **R7 conformance passes** (`tests/conformance.test.ts`, part of the manager suite): the §9 bridge, the contracts'
  unit/pilot payloads and the pilot line are untouched. The selector changes *which fighter* is in the line-up, never
  how a pilot line is built; entrances ride in `deploy`/`zone`, and "Start now" in its own file.
- **Manager:** typecheck ✓ lint ✓ test ✓ **1,242** (118 files, Postgres integration included) build ✓.
- **Fork:** `:megamek:gatewayTest` — final full run **140 passed, 1 failed** (`CrossPlayTest`, see below); with
  `CrossPlayTest` rerun alone at the final state **3/3 green** (10 browser orders over 4 rounds each). The E1+E2
  commit's full run was **138/138 green**. New this run: `S7StartNowLiveTest`, `S7BoardRendersTest`, the E1/E2
  entrance and board tests, the `s7.seat-start/1` reader.
- Live-game flakes seen this run: `S7SpaLiveTest` once (no ranged shot in 8 rounds; passed alone twice and in the
  next full run) and **`CrossPlayTest` in 2 of 4 full runs**: its point-blank close duel (`GatewayTestCloseDuel.mms`)
  ended by a kill in round 1–2, before the browser had sent the 6 orders the test asks for (3 and 4 orders). The
  test uses none of the code this run changed (no S7 board, seat or start path); alone it passed 5 of 5. Worth
  hardening (assert orders per round played, or a longer-range scenario) — not done here.

## 8. Open for John

- Confirm or refine: Steiner's ramps (north = side A), the three mains' west/east ends, the primary-character
  default, and the ladder stable rule for a brought fighter.
- The Reaches venues' tags remain open.
- The arena-maps PDF: the tileset PNGs + manifest are in `outputs/_arena_tiles/` for its small images.
