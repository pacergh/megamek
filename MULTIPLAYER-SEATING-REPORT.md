# MegaMek multiplayer seating + arena ratification amendments — final report

**Cross-repo run, 2026-11-10.** Fork `feature/multiplayer-seating` (from `feature/arena-wiring`) · manager
`feature/multiplayer-seating` (from `feature/arena-wiring`). One commit per milestone in the repo it touched; nothing
pushed. License wall held: gateway/engine/client code only in the fork (GPL headers); in the manager only the
launch/seat-assignment/link code, config, services/UI and tests. The two share only versioned JSON
(`s7.seat-request/1`, `s7.seat-grants/1`, `s7.arena-boards/2`, the scenario fixtures) and the tokens — byte-identity
tests on both sides.

| milestone | fork | manager |
|---|---|---|
| **P1** per-seat join tokens + spectator token | `3489903029` (+ `abcb47b4df` sample fixture) | — |
| **P2 + P3** seat assignment, seat/watch links | — | `da3b6c7` |
| **P4 + P5** observer mode, live multi-seat bouts | `56e6f40f9e` | (the e2e is a run, not a commit) |
| **R1** flags ratified (canon first) | in `c102b33c9f` (generator flag) | `4db7290` |
| **R2 + R3** arena briefing; west/east entrances | `c102b33c9f` | `3a470ac` |
| **R4** Ishiyama random layout + deployment | `c102b33c9f` | — |
| milestone reports | P1 `38e9ce6564`, P4–P5 + this report (last commit) | P2–P3 `5f7ce9f`, R1–R4 `ff45841` |

## 1. The token design (P1)

- **In — `s7.seat-request/1`** (`seat-request.json` beside `scenario-input.json`): `{ contract, boutId,
  joinDeadlineSeconds (5–86400), seats: [{ faction, unitId }] }` — the factions a person flies, each cross-checked
  against its unit in the scenario-input. Read strictly by the gateway (`S7Seats`); a bad one fails the launch (exit 2).
  The scenario-input's unit and pilot payloads are untouched: seats ride beside the pilot line.
- **Out — `s7.seat-grants/1`** (`seat-grants.json`, written once the game is loaded, owner-readable, atomic): one
  **join token** per human seat `{ faction, side, unitId, playerId, token }` and one **spectator token**. Tokens are per
  bout, 24 random bytes (base64url), and carry what they open in their prefix (`a-101-…` = side A's unit 101;
  `watch-…`). This file is the launch's answer: the manager's local orchestrator writes the request, removes any stale
  grants, and waits for them (`MEGAMEK_SEAT_GRANTS_TIMEOUT_SECONDS`, 120 s; it fails cleanly if the server dies first).
- **Enforcement** (`SeatManager`, `GatewayServer`, `CommandHandler`): with grants, only granted seats open, each only
  with its own token (`seat-token-needed`, `bad-seat-token`, `princess-seat`); the same link reopens a held seat from
  another tab or device; a seat orders only its own player's units (`not-your-unit`). The omniscient feed and
  `/state` need `?watch=<spectator token>`; a watcher is read-only (`read-only` for every command).
- **Princess**: every combatant not in the request from the start (whatever `--bots` or the MMS say); at the join
  deadline every unclaimed seat; after the deadline any seat its player gives back or abandons (past `--seat-grace`).
  A bout never waits on a human (`S7SeatFallback`).
- **Client 0.10**: join link `/?seat=<faction>&token=<join token>`, watch link `/?watch=<token>` (carried onto the
  socket); the "Play as" picker is hidden for token-only bouts. `hello` adds `seatTokens`, `watchToken`.
- Known limit, unchanged by this run: MegaMek's own TCP port still admits a Java client by player name (MegaMek has no
  per-player password). Keep the game port unreachable from players' machines; hand out only the web links.

## 2. The seat-assignment model and the variants it covers (P2)

`SeatAssignment (boutId | simulatorRunId, fighterId) → userId`; **no row = Princess** (the unchanged default). The
pure model (`src/lib/seating.ts`) lines the contract's combatants up with the campaign's fighters and classifies the
plan; the same model covers **player vs player** (a 1v1 with a person each side), **player vs the GM**, **N players vs
the GM**, **2v2 / 3v3 / 4v4** with any seats human or Princess, a **multi-human free-for-all**, **solo vs Princess**
and **all Princess**. Policy: **`canAssignSeat`** — the GM, or the runner of that combatant's stable; **`canHoldSeat`**
— the GM any side (a seatable participant, never required), a player only their own character, read as the
established `controlsFighter` (their player character, or a fighter of a stable they run)
**`[app-written — confirm with John]`**. Guard `requireSeatAssigner`; archived campaigns refused; seats fixed while a
game server runs. Launch: the 1v1 ladder launch, `format-launch` (/3) and `simulator-launch` build the request from the
plan and keep the issued seats on the `GameSession` (`seats`, `spectatorToken`, `joinDeadline`) with a `seating`
event. A sim's character defaults to its player (else whoever set the run up), a chosen campaign opponent to its
player; wingmen and NPCs are Princess unless seated. A holder who left the campaign drops back to Princess at launch.

## 3. Where the links surface (P3)

- **Bout page** and each scheduled **simulator run** (stable page), before launch: **Who flies what** — every
  combatant, its holder and the variant ("player vs player", "2 players vs the GM", "A: 1 human · B: 1 human, Princess
  flies 2"…), with a picker on the seats the viewer may set. Both sides see it.
- Once live: **Participants** — each member sees their own **Take your seat** link (the GM too if flying), everyone
  else (every other member, and the GM when not flying) the read-only **Watch** link; Princess's seats are named;
  copy-to-share buttons; the join deadline. The bare web-client link is hidden for seated games.
- **Quick Match** (campaign-unconnected): "Who takes a seat" — only me / my whole side / every 'Mech; the live match
  lists each seat's link (whoever opens it flies it) and the watch link, to share by URL.

## 4. Observer mode, end to end (P4)

A watch link opens the **existing** read-only client (no new client was forked): the live board, units, log and
readout, no orders. The gateway admits it only with the spectator token and refuses every command it sends
(`read-only`); a connection with neither token gets no feed (`hello.spectators=false`, `/state` → `no-state`).
Confirmed live three ways:

- `S7SeatTokensLiveTest` — the watcher sees all four combatants of a seated 2v2; `done`, `pass`, `move` → `read-only`.
- The two seated bouts below — the watcher followed each to its end in real time (41 and 195 state frames across 33
  and 138 round:phase steps) and all 5 commands it tried mid-bout were refused.
- Through the manager — the GM's **Watch** link (from the live Participants panel) on the packaged gateway: 148 state
  frames over 128 steps, a `pass` for unit 101 refused `read-only`; a stranger's socket got no feed and
  `seat-token-needed` when it tried Alice's seat.

## 5. The live multi-seat bouts (P5)

Real dedicated server, the manager's own fixtures, every human a browser on its own join token (`SeatPilot`: deploys
and acts only through its seat's commands), Princess on the rest, a watcher on the watch link
(`S7PvpSeatsLiveTest`, `S7TeamSeatsLiveTest`; records in `megamek/build/gateway-s7-seats/`):

| bout | humans (orders from their own seat) | Princess | result |
|---|---|---|---|
| **PvP 1v1**, The Highmount 16×17 (`/2`) | Kai Vance 5 (deploy 1, move 2, fire 2) · Dex Orlov 5 (deploy 1, move 2, fire 2) | — | `s7.bout-result/1`: Kai won, Dex ejected in round 2 (an earlier run: round 5, 11 and 10 orders) |
| **2v2**, The Sortek 22×19 (`/3`) | Kai Vance 25 (deploy 1, move 10, fire 10, physical 3, pass 1) · Dex Orlov 11 (deploy 1, move 4, fire 5, physical 1) | Mara Quist, Ivo Brandt | `s7.bout-result/2`, all four combatants: turn-limit draw at round 10 |

Both humans kept their seats (no Princess take-over), every order went through the engine, and each result arrived
signed at the mock manager endpoint as the right contract with per-combatant detail.

**Through the manager** (the packaged gateway via the local orchestrator; the dev server on :3000 ingesting) — a
seated PvP duel at The Sortek: the launch waited **8.1 s** for the grants; the session stored both seats (`a/101` →
Alice, `b/201` → Bob) and the spectator token; Alice and Bob each got one join link and no watch link, the GM the
watch link only; Alice joined from hers. Then both humans walked away: Bob's seat went to Princess at the 20 s join
deadline, Alice's after the 2-minute seat grace; Princess played it out and the gateway's signed `/1` reached the dev
server, which recorded **"Bram (Shadow Hawk SHD-2H) defeated Ash (Wolverine WVR-6R)", source `megamek`**, session
stopped ("ejected"). A second, seated 2v2 launched from the bout page's own **Launch** form showed the live
**Participants** panel per member (Alice and Bob their own **Take your seat** links, `a-101-…` / `b-201-…`; the GM
**Watch**; Princess's two seats named) and, in the dist's log, both sides entering through zone 1 (west) and zone 2
(east). Record: `megamek/build/gateway-s7-seats/manager-e2e-pvp.log`.

**Seen on the way (live-game timing, not contract issues):** one 2v2 run stalled when Dex's seat view stayed on the
physical-attack report after the server had moved to the end of the round, so the seat never sent its Done; the test
pilot now does what a person would and presses Done again after 6 s without a new state (counted in the summary: 0 in
the passing run). `S7SpaLiveTest` once captured no ranged shots in a full run and passed alone. And a session launched
from a script, not the dev server, is marked stopped by the next page refresh (the server only knows its own
handles — pre-existing): the e2e restored it; launches from the UI are unaffected.


## 6. Arena ratification amendments

### R1 — the flag-ratification ledger (`[app-written]` → `[canon — confirmed 2026-11-10]`)

The design doc carries the confirmed numbers first (rule 9): `docs/economy-arena-design.md` §10 (boards as built,
sizes by class, FFA places), §12 (team Quick Match sizes), §13 (simulator prices, grants, weekly cap, line-up).

| # | the call | where (file:line) |
|---|---|---|
| 1 | The 20 generated boards' layouts, terrain mixes and seeds | fork `S7ArenaBoards.java:84` (`FLAG`, stamped into every board header and every `arena-boards.json` entry), `:523`; manager `src/lib/arena-boards.ts:14` |
| 2 | Board size by class: C1 16×17 · C2 22×19 · C3 26×21 · C4 30×21 · Defiance 36×25 | fork `S7ArenaBoards.java:66`; design doc §10 |
| 3 | FFA placings from an engine result (winner, then how long each lasted, then 'Mech left, then id) | manager `src/lib/megamek/ingest.ts:102`; design doc §10 |
| 4 | Team Quick Match sizes (1–4 a side; FFA you + 2–11) | manager `src/lib/quick-match.ts:181`; design doc §12 |
| 5 | Simulator prices 150k / 400k / 900k and grants +1 / +2 / +3 TP | manager `src/lib/simulators.ts:19`; design doc §13 |
| 6 | Simulator weekly cap (3 TP a character a clock week) | manager `src/lib/simulators.ts:32`; design doc §13 |
| 7 | Simulator line-up (up to 4 opponents, 3 wingmen) | manager `src/lib/simulators.ts:36`; design doc §13 |

Changed rather than ratified as-is (R2–R4): the zones (now west/east), the fixed Ishiyama tiles (now drawn per bout),
and Defiance's gate numbering (team gates now west/east). No behaviour change otherwise.

### R2 — the arena on the battle-planning screen

Every arena now carries a **description + features**: the fork's board map is `s7.arena-boards/2` (= /1 plus each
board's `description`, also written into each generated board's header) — the 20 generated boards as their painters
draw them, the mains as their stock boards are. The manager's `src/lib/arena-briefing.ts` builds the briefing for any
venue — the 5 mains, the 20 generated arenas, Ishiyama, Defiance and the **Reaches venues** (Hartford Gardens,
Scrapyard, The Pool, Mud Pit, King of the Mountain; their character from the book, cited, their tags and
jump-vs-ground notes `[app-written — confirm with John]`): the description, the canon theme, terrain, hazards, class
and weight ceiling, the jump-vs-ground note and where each side comes in. The **bout page** shows it to both sides while
the bout is scheduled, before the MegaMek session launches (`ArenaBriefingCard`), as the Quick Match screen already did.
Tests: `tests/arena-briefing.test.ts` — a main (The Factory; Steiner Stadium in the render), a generated arena (The
Piers; The Highmount in the render), Ishiyama, Defiance and a Reaches venue, and the card's static render carrying the
description and every feature. Seen live on the dev server: Bob's page for a scheduled Sortek bout showed "Arena: The
Sortek · Class 2, medium (≤ 55 t)", the board, terrain, the jump note and "Side A from the West plaza (west), side B
from the East plaza (east)".

### R3 — west/east entrances on every board

- **The 20 regenerated** (`./gradlew :megamek:generateS7ArenaBoards`): zone 1 along the **west** edge, zone 2 along the
  **east** (2–3 columns, as deep as the old north/south bands); **Defiance** keeps its eight zones with its team gates
  now west (1) and east (2), north/south gates 3/4, the pens 5–8 (FFA order unchanged: 5, 8, 6, 7, 1, 2, 3, 4). Layouts,
  sizes, terrain and seeds are untouched — one exception: **The Riverside**'s river runs down the west edge, so it gains
  landing stages across the shallows to the seawall's stairs ("West landing"), or its west entrance would be cut off.
- **The gateway seats every bout west/east at load** (`S7Boards`, any version, `/1`–`/3`): through the entrances on our
  boards, along the west/east map edges on a stock board (the mains and the Reaches venues aren't repainted), whatever
  edge the MMS named; a free-for-all alternates them (a, c, e … west; b, d, f … east). The manager's generator now
  writes `deploy: W` / `E` too (an FFA alternating), and an FFA on our boards takes the two entrances in turn.
- `arena-boards.json` regenerated and copied to the manager (byte-identical test); the scenario fixtures regenerated by
  the manager and copied to the fork (byte-identical tests on both sides).
- Tests: `S7ArenaBoardsTest` — every generated board has a zone on the west edge and one on the east, every zone hex
  standable, **a walking route from west to east**; `S7EntrancesTest` — the mains (Factory, Steiner Stadium, Jungle,
  Davion Arena) deploy W/W/E/E, a `/2` duel on our board enters through zones 1/2, an FFA alternates (stock edges, our
  entrances). The Arena Maps PDF is yours to refresh.

**The arena → board map after R3:**

| district | class | arena | board | size | entrances (A west / B east) · FFA |
|---|---|---|---|---|---|
| cathay | 5 | The Jungle | `solaris/30x17 TheJungle.board` | 30×17 | west / east map edges |
| cathay | 3 | The Celestial | `Solaris VII Arenas/26x21 The Celestial.board` | 26×21 | West steps / East steps · alternate |
| cathay | 2 | The Ceres Bowl | `Solaris VII Arenas/22x19 The Ceres Bowl.board` | 22×19 | West stand / East stand · alternate |
| cathay | 1 | The Piers | `Solaris VII Arenas/16x17 The Piers.board` | 16×17 | West quay / East quay · alternate |
| cathay | 4 | The Labyrinth | `Solaris VII Arenas/30x21 The Labyrinth.board` | 30×21 | West gate / East gate · alternate |
| blackhills | 5 | Davion Arena | `solaris/26x12 BorealReach.board` | 26×12 | west / east map edges |
| blackhills | 3 | Achernar Yards | `Solaris VII Arenas/26x21 Achernar Yards.board` | 26×21 | West hardstand / East hardstand · alternate |
| blackhills | 1 | The Highmount | `Solaris VII Arenas/16x17 The Highmount.board` | 16×17 | West ridge / East ridge · alternate |
| blackhills | 2 | The Sortek | `Solaris VII Arenas/22x19 The Sortek.board` | 22×19 | West plaza / East plaza · alternate |
| blackhills | 4 | Guzman Grounds | `Solaris VII Arenas/30x21 Guzman Grounds.board` | 30×21 | West shanties / East shanties · alternate |
| kobe | 5 | Ishiyama | `Ishiyama tiles, 2×2 (sample: IshiyamaNESW01, IshiyamaNESW07, IshiyamaNESW14, IshiyamaNESW22)` | 20×20 | random starts; tiles drawn per bout |
| kobe | 4 | The White Lotus | `Solaris VII Arenas/30x21 The White Lotus.board` | 30×21 | West gate / East gate · alternate |
| kobe | 1 | The Warren | `Solaris VII Arenas/16x17 The Warren.board` | 16×17 | West alleys / East alleys · alternate |
| kobe | 3 | Luthien Hall | `Solaris VII Arenas/26x21 Luthien Hall.board` | 26×21 | West avenue / East avenue · alternate |
| kobe | 2 | The Shrine Grounds | `Solaris VII Arenas/22x19 The Shrine Grounds.board` | 22×19 | West courtyard / East courtyard · alternate |
| montenegro | 5 | The Factory | `solaris/24x21 TheFactory.board` | 24×21 | west / east map edges |
| montenegro | 3 | The Irian | `Solaris VII Arenas/26x21 The Irian.board` | 26×21 | West approach / East approach · alternate |
| montenegro | 2 | The Allman Pit | `Solaris VII Arenas/22x19 The Allman Pit.board` | 22×19 | West end / East end · alternate |
| montenegro | 1 | The Docklands | `Solaris VII Arenas/16x17 The Docklands.board` | 16×17 | West wharf / East wharf · alternate |
| montenegro | 4 | The Scrapworks | `Solaris VII Arenas/30x21 The Scrapworks.board` | 30×21 | West spoil / East spoil · alternate |
| silesia | 5 | Steiner Stadium | `Solaris VII Maps/30x17 Coliseum.board` | 30×17 | west / east map edges |
| silesia | 2 | The Black Thorne | `Solaris VII Arenas/22x19 The Black Thorne.board` | 22×19 | West embankment / East embankment · alternate |
| silesia | 1 | Shieldhall | `Solaris VII Arenas/16x17 Shieldhall.board` | 16×17 | West lawn / East lawn · alternate |
| silesia | 3 | The Riverside | `Solaris VII Arenas/26x21 The Riverside.board` | 26×21 | West landing / East promenade · alternate |
| silesia | 4 · multi | Defiance Arena | `Solaris VII Arenas/36x25 Defiance Arena.board` | 36×25 | West gate / East gate · pens 5,8,6,7,1,2,3,4 |

### R4 — Ishiyama: a random layout and random deployment per bout

**Basis.** Solaris VII Player's Book p.54: Ishiyama is a secret, variable, multi-level tunnel-and-cavern arena; its
'Mechs are transported to random locations and fight with no known layout. **Model** (`S7Ishiyama`, within the
engine's means — a board can't change mid-fight):
- **The layout is drawn per bout** from the Ishiyama tile set (the 49 stock `solaris/10x10 Ishiyama*` caverns, whose
  names give their open edges): a 2×2 whose corners are each open towards the other three, so the caverns join, four
  different tiles. The draw is seeded by the bout's id — fixed for that fight (a relaunch gets the same board), different
  for the next. It is set on the game before anyone can see or play it, so it is **fixed once the bout starts**.
- **Random deployment**: every combatant gets a random open cavern hex (no rock, water or building) of its own, kept
  apart from the others, painted as a one-hex-radius deployment zone it starts in — not the west/east entrances.
  Hazards stay the engine's: the caverns' water and rock (mines already exist for more).
- Tests (`S7EntrancesTest`): two Ishiyama bouts get different tile arrangements, the same bout the same; every corner
  fits; 50 bouts give ≥ 45 layouts; each combatant a start of its own, on standable hexes, apart, not W/E; two bouts'
  starts differ. The board map keeps a sample layout for previews; the manager's briefing says it's drawn per bout.

## 7. R7 conformance and the gates

- **R7 conformance passes** (`tests/conformance.test.ts`, 5 ✓): the §9 bridge, the contracts' unit/pilot payloads and
  the pilot line are untouched — seat and observer tokens ride beside the pilot line (a separate contract, files and
  sockets), never inside it.
- **Manager:** typecheck ✓ lint ✓ test ✓ **1,227** (118 files, Postgres integration included) build ✓.
- **Fork:** `:megamek:gatewayTest` ✓ **135 tests, 0 failures** (final full run; earlier full runs had one live-game flake each, §5) (cross-play and the seated live bouts included); client `npm run build` ✓.

## 8. Open for John

- `[app-written — confirm with John]`: "a player only in their own character's unit" read as *controls the fighter*
  (their player character, or a fighter of a stable they run) — `src/lib/policy.ts` `canHoldSeat`; the Reaches venues'
  terrain/hazard tags and jump-vs-ground notes (`src/lib/arena-briefing.ts`).
- The join deadline default (15 min, `MEGAMEK_JOIN_DEADLINE_SECONDS`) and the seat grace (2 min) are operating
  settings, not canon; say if you want other defaults.
- MegaMek's game port still takes a Java client by player name: keep it off the players' network (the web links are the
  supported way in).

