# Solaris VII arena boards and map pools

The Solaris VII campaign manager's arenas, as MegaMek boards. Generated data, not code; nothing here is a MegaMek
Data (CC BY-NC-SA) board — the stock boards are only referenced by path.

| file | what | written by |
|---|---|---|
| `Solaris VII Arenas/*.board` | the campaign's **own** first-pass boards for the 20 Solaris City arenas that are not a district's canonical main (Classes 1–4, design doc §10) | `megamek.gateway.S7ArenaBoards` |
| `arena-boards.json` (`s7.arena-boards/1`) | the 25-arena → board map the manager reads: the 5 Class-5 mains on their canonical stock boards (Ishiyama = four `solaris/` 10×10 cavern tiles, 2×2), the 20 on ours; sizes, deployment zones, team/FFA zone picks | `megamek.gateway.S7ArenaBoards` |
| `training-maps.json` (`s7.training-maps/1`) | the BattleMech training simulator's map pool (design doc §13): the stock Solaris boards no arena uses (the VictorMorson Solaris Arena set + the `solaris/` leftovers), with a size and terrain blurb each | `megamek.gateway.S7TrainingMaps` |

The manager keeps byte-identical copies of the two JSON files (its tests check them against these).

## Re-cutting a board

```bash
./gradlew :megamek:generateS7ArenaBoards                               # all twenty + the map
./gradlew :megamek:generateS7ArenaBoards -PboardArgs="--ascii piers"   # preview one as text, write nothing
./gradlew :megamek:catalogueS7TrainingMaps                             # the training pool
```

Each board's painter (theme + class → terrain) and seed is in `S7ArenaBoards.java`. Sizes by class, the terrain
mix, the zones and the seeds are **`[app-written — confirm with John]`**; the themes and classes are canon.

**Hand edits:** open a board in MegaMek's board editor, save it, and change its header line `# s7-generated:` to
`# s7-hand-edited:`. The generator then keeps the file (unless `--force`). When John supplies higher-resolution maps,
replace a file outright and mark it hand-edited the same way; keep deployment zone 1 (side A, north) and zone 2 (side
B, south), and Defiance Arena's zones 1–8.

**Installed where the engine looks:** `stageS7Boards` copies `Solaris VII Arenas/` into the local `data/boards/`
mirror (tests and `runGateway` depend on it), and `gatewayServerDist` ships it under `data/boards/` beside the stock
packs (plus the VictorMorson Solaris Arena set, for the training pool).

## Zones

Every generated board paints **zone 1** along the north edge and **zone 2** along the south (a team bout's side A
and side B). **Defiance Arena** (36×25, the multi-format coliseum) adds west/east gates (3, 4) and four corner pens
(5–8); a free-for-all there takes zones 5, 8, 6, 7, 1, 2, 3, 4 in side order. Stock boards have no zones: a bout
there deploys on map edges.
