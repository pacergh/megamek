# Solaris VII arena boards and map pools

The Solaris VII campaign manager's arenas, as MegaMek boards. Generated data, not code; nothing here is a MegaMek
Data (CC BY-NC-SA) board — the stock boards are only referenced by path.

| file | what | written by |
|---|---|---|
| `Solaris VII Arenas/*.board` | the campaign's **own** first-pass boards for the 20 Solaris City arenas that are not a district's canonical main (Classes 1–4, design doc §10) | `megamek.gateway.S7ArenaBoards` |
| `arena-boards.json` (`s7.arena-boards/3`) | the 25-arena → board map the manager reads: the 5 Class-5 mains on their canonical stock boards (Ishiyama = `solaris/` 10×10 cavern tiles, 2×2, a sample layout: each bout draws its own), the 20 on ours; sizes, deployment zones, team/FFA zone picks, (/2) each board's `description` for the battle-planning screen, and (/3) the north/south pair and each arena's `start` rule (its entrances in side order, note, book cite, flag) | `megamek.gateway.S7ArenaBoards` |
| `training-maps.json` (`s7.training-maps/1`) | the BattleMech training simulator's map pool (design doc §13): the stock Solaris boards no arena uses (the VictorMorson Solaris Arena set + the `solaris/` leftovers), with a size and terrain blurb each | `megamek.gateway.S7TrainingMaps` |

The manager keeps byte-identical copies of the two JSON files (its tests check them against these).

## Re-cutting a board

```bash
./gradlew :megamek:generateS7ArenaBoards                               # all twenty + the map
./gradlew :megamek:generateS7ArenaBoards -PboardArgs="--ascii piers"   # preview one as text, write nothing
./gradlew :megamek:catalogueS7TrainingMaps                             # the training pool
```

Each board's painter (theme + class → terrain) and seed is in `S7ArenaBoards.java`. Sizes by class (C1 16×17,
C2 22×19, C3 26×21, C4 30×21, Defiance 36×25), the terrain mix and the seeds are **`[canon — confirmed 2026-11-10]`**,
as are R3's west/east entrances (E1 adds north and south); the themes and classes were canon already.

**Hand edits:** open a board in MegaMek's board editor, save it, and change its header line `# s7-generated:` to
`# s7-hand-edited:`. The generator then keeps the file (unless `--force`). When John supplies higher-resolution maps,
replace a file outright and mark it hand-edited the same way; keep deployment zones 1–4 (west, east, north, south)
on their edges, and Defiance Arena's zones 1–8.

**Installed where the engine looks:** `stageS7Boards` copies `Solaris VII Arenas/` into the local `data/boards/`
mirror (tests and `runGateway` depend on it), and `gatewayServerDist` ships it under `data/boards/` beside the stock
packs (plus the VictorMorson Solaris Arena set, for the training pool).

## Zones

**Four entrances** (E1, 2026-11-10; R3's west/east confirmed by John the same day). Every generated board paints
**zone 1** along the west edge, **zone 2** along the east (2–3 columns, full height), **zone 3** along the north and
**zone 4** along the south (2 rows, between the west and east bands), with a walking route between every two. A
two-sided bout (1v1 or team) enters by an opposite pair — west/east, or north/south when its sides' `deploy` edges
are N and S (the manager's `MEGAMEK_DUEL_ENTRANCES=north-south`); a free-for-all goes round all four (W, E, N, S).
**Defiance Arena** (36×25, the multi-format coliseum) has its four gates (1 west, 2 east, 3 north, 4 south) and four
corner pens (5–8); a free-for-all there takes zones 5, 8, 6, 7, 1, 2, 3, 4 in side order. **The mains** start by
their own rules (E2, `S7ArenaBoards.MAIN_STARTS`, the map's `start`): Steiner Stadium by its ramps at either end
(Player's Book p.60; painted at load round the floor's north and south ramp mouths, hexes 1602 and 1616 of the
Coliseum), The Factory, Davion Arena and The Jungle at their west and east ends `[app-written — confirm with John]`.
Other stock boards (the Reaches venues) are seated along their map edges the same way as ours (`S7Boards`).
**Ishiyama** has no entrances: a fresh random layout of its cavern tiles each bout, and every combatant at a random
start of its own (`S7Ishiyama`; Player's Book p.54).
