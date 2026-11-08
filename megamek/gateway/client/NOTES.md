# Spectator client — decision notes

Short log of the decisions behind `megamek/gateway/client/` (branch `feature/spectator-client`).

## Toolchain
- Vite 8 + TypeScript 7 (the native `tsc`) + Vitest 5, no UI framework: the client is one canvas plus a few DOM
  panels, so plain TS modules keep the bundle tiny and the frame loop obvious.
- `npm run build` = `tsc --noEmit` + `vitest run` + `vite build`, so a contract or geometry regression fails the build.
- `base: "./"` — relative asset URLs, so `dist/` works wherever the gateway mounts it.

## M1 — typed contract
- **Hand-written types** (`src/protocol.ts`) rather than generated ones: the Java records don't say which reference
  fields are really nullable, and hand-written types can say `activePlayerId?` / `pos: Position | null` precisely.
- Each interface has a runtime descriptor (`RECORDS`, `FRAMES`) checked with `satisfies Record<keyof T, ...>`, so the
  compiler rejects a descriptor that is missing or adds a key.
- `test/contract.test.ts` parses the Java sources and fails on drift:
  `ViewModel.java` (names, order, basic types, NON_NULL→`?` vs ALWAYS→`|null`), the Java wire-contract test's
  `Set.of(...)` assertions, `Frames.java` hello/error/pong fields, `PROTOCOL` and `SCHEMA_VERSION`, and validates
  `docs/sample-state-frame.json`. Verified by mutating `ViewModel.java` and `ViewModelBuilderTest.java` — both fail.
- Dev builds also validate the first live `state` frame and `console.warn` any drift (warn, not error).
- Socket URL: `?ws=` overrides; the Vite dev server defaults to `ws://localhost:8080/ws`; a build served by the gateway
  uses its own origin's `/ws`. Reconnect with exponential backoff (0.5 s → 10 s), `ping` every 10 s for latency.

## M2 — hex board
- **Geometry is MegaMek's, not a regular hexagon:** 84×72 px hexes (`HexTileset.HEX_W/H`), columns 63 px apart
  (`BoardView.HEX_WC`), odd 0-based columns 36 px lower, outline = `BoardView.HEX_POLY`, neighbours =
  `Coords.xInDir/yInDir`. `test/hex.test.ts` checks `hexTopLeft` and `neighbor` against straight ports of those Java
  methods, compass directions of all six neighbours (0 = N, clockwise), and hit-testing of every hex on a 16×17 board.
- Facing vectors point at the actual neighbour centre (60.3° rather than 60° in the 84×72 geometry), so a facing tick
  points exactly at the faced hex.
- **Board cache:** the board is drawn once into an offscreen canvas (2× resolution, capped at 8192 px / 48 Mpx) and
  blitted every frame; a content hash of the hexes skips re-rendering when consecutive `state` frames carry the same
  map (they always do today — see recommendations). 16×17 renders in ~15 ms.
- **Palette:** our own flat tinting, not MegaMek tile art. Ground colour from an elevation ramp; terrain fills for
  water (by depth), woods/jungle (by density), rough, rubble, swamp, sand, snow, pavement, buildings, etc., with small
  procedural overlays (trees, ripples, rubble dots) seeded per hex so they never flicker. Contour lines on every hex
  side where the level drops, thicker for bigger drops. Badges: `L<level>`, `D<depth>`, `B<height>`, `Br<elev>`.
- Ignored as visual noise: `ground_fluff`, the other `*_fluff`, the engine's automatic `incline_*`/`cliff_bottom`,
  `foliage_elev`, and building/bridge/fuel-tank attribute terrains (`*_cf`, `*_elev`, ...), which only feed badges.
- **Roads and bridges:** the wire has no terrain exits, so — like MegaMek's automatic exits — a road/bridge strip runs
  towards each neighbour that also has road, bridge or pavement. Correct for the sample map; a board with deliberate
  non-connecting exits would look different from the Java client (recommendation: put exits on the wire).
- **Camera:** fit-to-view until the user pans/zooms (double-click or `0` refits); wheel/trackpad zoom at the cursor,
  drag to pan, two-finger pinch, `+`/`-` keys. Redraws only on demand via `requestAnimationFrame`.
- `?demo` renders `docs/sample-state-frame.json` without a gateway (lazy chunk; not loaded otherwise).

## M3 — units
- Tokens: owner colour = MegaMek's default `PlayerColour` RGB from `GUIPreferences` (a test checks the map covers
  every enum constant), black-outlined disc, white facing wedge pointing at the faced hex side, inner bar for a
  differing secondary (torso/turret) facing, `UnitType` glyph (M, T, V, BA, I, P, ...; `EJ` for ejected MekWarriors,
  which arrive as Infantry), heat badge when heat > 0 (amber ≥5, orange ≥10, red ≥15), armor + internal bars, short
  model label when zoomed in enough, `SD`/`PR` pips for shutdown/prone, grey with a red X when destroyed/doomed.
- The acting player's units that are not `done` get a dashed ring; `done` units are slightly dimmed.
- Several units in one hex (a 'Mek and its ejected pilot) are offset into a small stack instead of overdrawing.
- Movement and facing tween over 260 ms (ease-out, short way round), capped below the playback step in M4, so the
  replay reads as motion instead of teleporting.
- Click a token (or a hex with units) or a list row to select; the detail panel shows chassis/model, owner, type,
  tonnage, position (MegaMek hex number + 0-based x,y) and facing, elevation, armor/internal current/max bars, heat,
  walk/run/jump MP, pilot name, gunnery/piloting, pilot hits as six boxes, and status flags. Selection survives new
  frames by unit id; Esc clears it.
