# Solaris VII arena boards and map pools

The Solaris VII campaign manager's arenas, as MegaMek boards. Generated data, not code; nothing here is a MegaMek
Data (CC BY-NC-SA) board — the stock boards are only referenced by path.

| file | what | written by |
|---|---|---|
| `Solaris VII Arenas/*.board` | the campaign's **own** first-pass boards for the 20 Solaris City arenas that are not a district's canonical main (Classes 1–4, design doc §10) | `megamek.gateway.S7ArenaBoards` |
| `arena-boards.json` (`s7.arena-boards/2`) | the 25-arena → board map the manager reads: the 5 Class-5 mains on their canonical stock boards (Ishiyama = `solaris/` 10×10 cavern tiles, 2×2, a sample layout: each bout draws its own), the 20 on ours; sizes, deployment zones, team/FFA zone picks, and (/2) each board's `description` for the battle-planning screen | `megamek.gateway.S7ArenaBoards` |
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
as are the west/east entrances; the themes and classes were canon already.

**Hand edits:** open a board in MegaMek's board editor, save it, and change its header line `# s7-generated:` to
`# s7-hand-edited:`. The generator then keeps the file (unless `--force`). When John supplies higher-resolution maps,
replace a file outright and mark it hand-edited the same way; keep deployment zone 1 (side A, west) and zone 2 (side
B, east), and Defiance Arena's zones 1–8.

**Installed where the engine looks:** `stageS7Boards` copies `Solaris VII Arenas/` into the local `data/boards/`
mirror (tests and `runGateway` depend on it), and `gatewayServerDist` ships it under `data/boards/` beside the stock
packs (plus the VictorMorson Solaris Arena set, for the training pool).

## Zones

**Entrances west and east** (confirmed by John 2026-11-10). Every generated board paints **zone 1** along the west
edge and **zone 2** along the east (side A and side B; a free-for-all alternates them). **Defiance Arena** (36×25,
the multi-format coliseum) has its team gates west and east (1, 2), north/south gates (3, 4) and four corner pens
(5–8); a free-for-all there takes zones 5, 8, 6, 7, 1, 2, 3, 4 in side order. Stock boards (the mains, the Reaches
venues) aren't repainted: the gateway puts side A on the west edge and side B on the east at load (`S7Boards`).
**Ishiyama** has no entrances: a fresh random layout of its cavern tiles each bout, and every combatant at a random
start of its own (`S7Ishiyama`; Player's Book p.54).
