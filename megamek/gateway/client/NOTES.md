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

## M4 — chrome and playback
- Header: phase · round · acting player (owner swatch), playback controls, queue length, Resync, connection state
  (dot + `live · <ping> ms` / `connecting…` / `offline`; hover for the socket URL and the hello frame's server,
  protocol and spectator id). Gateway `error` frames show as a toast.
- Side panels: players (swatch, team, bot/observer tags, live units, acting marker), selected unit, unit list, log.
- **Game log:** the gateway sends only the previous + current round (≤150 lines). The client keeps every round it has
  seen (a round is replaced only by a copy with at least as many lines, so cap-truncated rounds never shrink) and
  resets on a new `gameId` — the panel is a whole-game log. Only changed rounds re-render; it follows the tail unless
  the reader scrolled up; report section headers ("Movement Phase", ...) are highlighted, dashed separators dropped.
- **Playback queue** (`?step=ms`, default 700, `0` = live — the spike page's behaviour): frames are shown at most one
  per step; a frame arriving when the queue is idle and the last frame is older than the step shows immediately (no
  added latency for slow human games). Controls: pause/resume (space), single step (→), "Live ⏭" to skip the backlog
  (L), pace selector (written back into the URL). Queue capped at 300 (oldest dropped, counted in the tooltip).
- **Catch-up (judgment call):** a full bot duel is ~100 frames in ~10 s, so at 700 ms/frame a looping server outruns
  the viewer forever. Above 40 queued frames the effective step shrinks in proportion (never below ¼ of the chosen
  step), shown as ⏩ next to the queue. `?catchup=0` restores the strict spike behaviour.
- Unit tweens follow the effective step (≤80 % of it) so units always land before the next frame.
- Lists update rows in place keyed by unit id — rebuilding them every frame swallowed clicks whose mousedown/mouseup
  straddled a frame (found while testing against a live bot game).
- Banner over the board in `lounge` ("Lobby — waiting for the next game") and `victory` ("Game over").
- **Gateway ordering issue seen live (not a client bug):** `seq` order is not always game order. E.g. seq 410
  `end_report` (heat 4) arrived before seq 411 `physical` (heat 7), then seq 414 `end_report` again. Cause in
  `GameBridge`: a debounced snapshot waits for the server lock on the executor thread while the game thread races on
  and enqueues immediate phase snapshots; the debounced one, built last from the newest state, is published first.
  Visible as a one-frame flicker of heat/phase. The client does not try to reorder (no build stamp on the wire to do
  it safely). **Fixed afterwards in `GameBridge`** (read-time stamps, FIFO publishing, stale frames dropped; covered
  by `GameBridgeOrderingTest`). A rarer engine-side race remains: `Server.disconnected` runs outside `serverLock` on
  a connection thread, which can garble round 1 after a `--loop` restart.

## M5 — served by the gateway
- `gateway.gradle`: `processGatewayResources` copies `client/dist/**` (no `*.map`) to classpath
  `megamek/gateway/client/`; `buildSpectatorClient` runs `npm ci` (if needed) + `npm run build`; `-PgatewayBuildClient`
  wires that in front of resource processing. Gradle does not require Node unless asked, so `gatewayTest` and engine
  builds keep working on machines without it. `dist/` is git-ignored (no build output committed).
- `GatewayServer` (transport only, **no wire-format change**): if `/megamek/gateway/client/index.html` is on the
  classpath, `/` serves it (`Cache-Control: no-cache`) and the client's hashed `assets/` are served as static files;
  otherwise `/` redirects to `/spectator-test.html` as before. The test page stays reachable either way.
- `GatewayServerTest.rootServesTheClientOrFallsBackToTheTestPage` covers both branches (verified with and without
  `dist/`; Gradle removes the stale copy when `dist/` is gone).
- Verified from the slim dist (`gatewayServerDist`, client inside `MegaMekServer.jar`) against a looping Princess
  duel: a passive DOM trace over ~2.5 games recorded every phase from deployment to victory, rounds 0–19, the
  game-over and lobby banners, the reset into the next game, an ejected pilot (`EJ` token, "ejected" in the list) —
  and zero page errors. The fallback test page still connects and renders.
- Ejected crews are recognised by `EjectedCrew`'s chassis names ("Pilot", "MekWarrior", "Vehicle Crew",
  "Spacecraft Crew from …"); the first heuristic (name contains "crew") missed the live "Pilot Unnamed".
- The browser logs its own "WebSocket connection failed" lines while the gateway is down; the client cannot suppress
  those and reconnects with backoff. Normal operation logs nothing above debug level.

---

# Web client track (branch `feature/web-client`)

Roadmap C1–C6 (spectator richness → per-player views → command path → interactive UI → cross-play → robustness).
Each milestone appends its plan and decisions here; the gateway-side notes are in `../README.md`.

## C1 — wire upgrades + spectator richness (protocol `mm-spectator/0.2`, schema 2)

Plan: (1) a separate `board` frame with every map's hexes, sent on connect and on change, `state` keeps only board
summaries + `boardRevision`; (2) terrain exits on the wire; (3) structured attacks from the engine's reports; (4)
victory info; (5) all boards of multi-board games. Bump protocol, update `ViewModel.java`/`Frames.java`, the Java
wire-contract test and `test/contract.test.ts`; consume everything in the client.

Decisions:
- **Board frame** `{type:"board", schemaVersion, gameId, revision, boards:[{id,name,width,height,hexes}]}`. The
  bridge rebuilds boards only when a board event fired (plus a 2 s safety tick) and publishes a new revision only when
  the hexes actually differ; the frame is always published before the first state naming its revision. The client
  keeps the last 8 revisions and draws each queued state on the map it was taken with (board frames bypass the
  playback queue). State frames went from ~23 KB to ~7 KB raw in the duel.
- **Exits** as a suffix on the terrain string, `"road:1@9"` (bit d = direction d), rather than a separate map: one
  string format, the descriptors stay `string[]`. Sent for every terrain whose `Terrain.getExits()` is non-zero (the
  engine computes automatic exits too, so ground fluff and inclines carry them; the client ignores those). Roads and
  bridges now follow the exits exactly; without exits (an old gateway) the neighbour guess is the fallback. Cliffs:
  `cliff_top` exits are drawn as heavy toothed edges.
- **Attacks** (`AttackExtractor`, gateway): read from the round's `Report`s by message id (3100/3115/3150/3155/…,
  4005/4010/4025/…, 6065/6070/6130/6175) plus the `data-entity-id` spans `Report.addDesc` writes and the engine's
  own `success`/`miss` markup. **No engine change, no rules**: every number is the engine's. Damage transfers (6130)
  are subtracted so each point counts once; a "Piloting Rolls"/fall/phase header ends the attack so fall damage is not
  credited to the last weapon (both found live, both covered by `AttackExtractorTest`). Values the reports don't
  carry (obscured double-blind copies) stay null. Current round only.
- **Victory**: `{draw, playerId, teamId, winners[]}` only in the victory phase, from `Game.getVictoryPlayerId/Team`
  (set by the engine before it enters the phase).
- **Client**: `AttackLayer` draws one line per attacker→target pair (solid orange = any hit, dashed grey = all
  missed, physical in gold), offset sideways so fire in both directions shows as two lines, with `hits/shots · dmg`
  labels when zoomed in; attacks not seen before animate (tracer, then a flash with `-N` on a hit or a puff on a
  miss), staggered in report order; a big batch (joining mid-round) is shown statically. `F` toggles. The unit
  detail panel lists the unit's attacks of the round. Victory banner names the winners. Board tabs appear for
  multi-board games (units are drawn per board).
- Not verified live: multi-board rendering (no multi-board scenario on this machine; covered by Java + unit tests).

## C2 — per-player filtered views (protocol `mm-spectator/0.3`)

Plan: give a connection a role (spectator vs seated player) and build a seated player's view through the server's
own visibility rules; client "play as" mode; tests that a player view hides what it should.

Decisions:
- **A seat is an engine client.** `join` makes the gateway connect a regular MegaMek `Client` (`SeatClient`) to the
  server over loopback under the player's name, exactly as a Java client would. The server therefore applies its own
  per-connection filtering (`TWGameManager.filterEntities`, `filterReportVector`, hidden units, obscured reports)
  to what it sends that client, and the gateway builds the player's view from that client's game with the same
  `ViewModelBuilder`. Nothing about visibility is re-implemented, and calling the server's private filters (which
  have side effects, e.g. `Report.addObscuredRecipient`) is avoided. The same client is the command path for C3.
- `GameBridge` now reads any `GameSource`: the server's game under `runUnderServerLock` (spectators), or a seat
  client's game on the Swing event thread, where `AbstractClient` applies server packets (`invokeAndWait`). Every
  connection follows one `Feed` (latest board + state, subscribers); seats report the *server's* game id (a client
  game has its own UUID, which would never change between games).
- **Seat rules are the server's:** only a ghost player (nobody connected) can be taken; the server's own name
  matching decides (a name that is not a ghost would get a renamed observer slot, which `Seat.open` detects and
  refuses as `seat-taken`). MegaMek has no connection password, so the gateway adds an optional `--seat-key`.
  `--no-spectators` turns off the omniscient feed for hidden-information games (it would show everyone everything).
- **Resume:** each seat has a random 128-bit token; `resume` re-attaches a connection (reload, dropped socket). A
  seat without a browser is kept `--seat-grace` seconds (default 120), then released (the player is a ghost again).
  The client keeps the token in `sessionStorage` (per tab) and resumes on reload; `?seat=<name>` joins on load.
- Client feedback requests (AMS assignment, domino, hidden point-blank shots, TAG/teleguided targets) are answered
  by `SeatClient` with the engine's own defaults (the auto-AMS pick bots use), so the game never waits on a browser.
- `PlayerView.ghost` added (open seats); `hello` now says `connectionId`, `role`, `spectators`, `seats`, `seatKey`;
  new `joined` / `left` frames; requests `join` / `resume` / `leave`.
- Client: "Play as" picker of open seats (seat key field when required), "Playing as X · Leave", "Your turn" badge,
  title shows ▶ on your turn. Switching feeds clears the playback queue and board revisions (revisions are per feed).
- **Engine bug found:** `AutosaveService.getAutosaveFilename` loops forever, holding the server lock, when an
  autosave of the same round already exists with the same-second timestamp (two games in one second, e.g. back-to-back
  tests). The test harness disables round autosaves; the engine fix is scheduled with C6.
- Tests: `PlayerSeatViewTest` (live server, double-blind + pitch black, opposite corners): the spectator sees both
  'Meks, Red's seat only the Rifleman, Blue's only the Marauder; seat taken once, `no-such-seat`, resume by token,
  `bad-token`, leave → takeable again. `GatewayServerTest` covers `--no-spectators` and `no-seats`.

## C3 — the command path (protocol `mm-spectator/0.4`)

Plan: a typed browser → gateway contract; translate commands into what a Java client sends so the server validates
them; (a) ready/done, (b) one movement with facing, (c) a firing declaration; tests for "same transition as a Java
client" and "illegal commands are refused by the engine".

Decisions:
- **Contract** = `Commands.java` records (strict Jackson deserialization: unknown fields are `bad-request`), mirrored
  in `protocol.ts` `COMMAND_RECORDS`; the contract test now parses `Commands.java` too (and checks
  `CommandHandler.TYPES` lists exactly the request records). Drift verified to fail the build.
- **Queries** run the engine's *client-side* code on the seat's (filtered) game, the same code behind the Java
  client's displays: `moveOptions` = `ShortestPathFinder.newInstanceOfOneToAll` from the unit (the movement envelope
  of `MovementDisplay.computeSimpleMovementEnvelope`, same max-MP rules per gear); `planMove` = `MovePath.findPathTo`
  + `rotatePathfinder` (click-to-move + final facing); `planAttack` = `WeaponAttackAction.toHit` per weapon (the
  firing display's numbers; note: without other declared attacks, so secondary-target modifiers only appear in the
  server's resolution). Nothing is computed by the gateway itself.
- **Commands** become the seat client's ordinary sends: `done` → `sendDone`, `move` → `moveEntity(MovePath)` (the
  same path `planMove` returns; `to` omitted = stand still), `fire` → `sendAttackData` with `WeaponAttackAction`s
  carrying the weapon's linked ammo exactly as `FiringDisplay` builds them (plus an optional `TorsoTwistAction`;
  empty = no attack, which also ends a physical-phase turn), `deploy` → `Client.deploy`.
- **The gateway never judges legality.** An illegal command is forwarded and the server deals with it as for a Java
  client: wrong unit / out of turn → refused (it re-sends the turn), path longer than the MP → recompiled and stopped
  at the first illegal step. The reply is an `ack {sent}` ("handed to the engine"); acceptance shows in the next
  state frames. Only things that cannot become a packet at all are refused by the gateway (`no-such-unit` in the
  seat's view, malformed JSON).
- Everything runs on the Swing event thread (the seat client's packet thread), one request at a time.
- Aerospace movement envelopes are not supported yet (`unsupported`); ground units are.
- Sub-steps (a)/(b)/(c) landed in one commit because they share the contract, the handler and the protocol bump
  (splitting them would have left a commit whose client contract test fails); each has its own test.
- Tests (`SeatCommandTest`, real server, `GatewayTestCloseDuel.mms`): two browsers acknowledge phases with `done`,
  move via envelope → plan → move (the plan is compared with a `MovePath` built directly with the Java client's API,
  and the server's resulting position/facing equal the plan), fire every weapon with a to-hit number (every declared
  weapon appears in the engine's resolved attacks), and end the physical turn with an empty declaration. Second test:
  spectator → `read-only`; unknown unit → `no-such-unit`; extra field → `bad-request`; moving the enemy's unit and
  moving out of turn are forwarded and refused by the server (positions unchanged, still the mover's turn); a path
  far beyond the MP is planned `legal:false`, sent anyway and stopped by the server on the last legal step.

## C4 — interactive client UI (protocol `mm-spectator/0.5`)

Plan: on top of C3, a gameplay UI over the filtered view: unit selection with reachable-hex movement planning and
facing, a firing UI (target, weapons, to-hit, declare), physical attacks, phase/turn controls with an unmistakable
"your turn"; spectator mode unchanged.

Gateway additions (0.5): `planPhysical` / `physical` (punch L/R/both, kick L/R, push; to-hit and damage from
`PunchAttackAction` / `KickAttackAction` / `PushAttackAction`, the Java physical display's sources), `deployOptions`
(the Java client's own check: `Board.isLegalDeployment(c, entity) && !entity.isLocationProhibited(c)`), `pass`
(what the Java Done button does with no orders, per phase: empty path / empty declaration / pre-phase packet),
**walk-on deployment** in `moveOptions`/`planMove`/`move` (`deployAt`, `deployFacing`: the unit is placed in the
seat's copy only while the path is built, which then starts with the engine's DEPLOY step — as
`MovementDisplay.addDeploymentToMovePath`; under the core rules units enter during the first movement phase, there is
no deployment phase), and `PlayerView.done` (the engine's per-player done flag).

Client (`src/play/`):
- `orders.ts` — pure: which mode the seat is in (`movement`/`firing`/`physical`/`deployment`/`pass` on my turn,
  `acknowledge` in report phases until the engine marks me done, `waiting` otherwise) and which of my units can take
  orders. It decides nothing about the rules; the server validates every order.
- `requests.ts` — requestId correlation, timeouts, cancel on disconnect/seat change, `Latest` to drop superseded hover
  plans.
- `overlayLayer.ts` — envelope coloured by the engine's movement type (walk green, run yellow, jump blue) with MP per
  hex, deployment hexes, the planned path (white; illegal tail red/dashed), final facing arrow, MP label, target ring.
- `controller.ts` — the Orders panel and board interaction. Movement: select a unit (auto-selected when it is the
  only one) → envelope → hover shows the engine's path → click plans → click again / R / Shift+R turn → Enter or Move;
  Stand still; walk-on units first click a deployment hex (entry facing defaults towards the board middle, ↺↻).
  Firing: click an enemy → weapon table (engine to-hit, reason on hover, ammo) with the usable weapons ticked → Fire N
  / No attack. Physical: click an adjacent enemy → options with to-hit and damage (likeliest pre-selected) → Attack /
  No attack. Report phases: Done, then "waiting for …" with each player's done flag. Esc drops a plan.
- **Engine rejection is surfaced:** after an order is sent, if 4 s later it is still our turn in the same phase and
  the unit has not acted, the panel says the server did not accept it and re-queries.
- Header: "Your turn" / "Press Done" badge; the acting player is only shown during turn phases (the engine leaves the
  last turn set through report phases — seen live). `?debug` exposes `window.mmDebug` (hex → page coordinates,
  state, mode) for scripted UI checks.
- Layout fix found live: flex panels with `min-height: 0` shrank under their content and the Orders panel overlapped
  Players; panels now keep their height and the side bar scrolls.

Bug found live and fixed: in a seat's view every attack had `attackerId` 0 — `Report.subject` is `transient`, so the
client's report copies carry none. `AttackExtractor` now takes unit ids from the engine's `data-entity-id` markup
first, the builder passes subject -1 for client-side games, and an attack whose attacker is hidden (double-blind) is
left out. Covered by `AttackExtractorTest` and a seat-view assertion in `SeatCommandTest`.

Verified live (two in-app browser tabs as Red and Blue on `GatewayTestCloseDuel.mms`): a full round by real clicks —
Blue plans and turns (NW → N, 3 → 4 MP) and moves; Red stands still; Red moves adjacent; both see each other's moves;
the firing table shows engine to-hit numbers; both kick in the physical phase (engine: 5+ vs 6 hit 12 RL, 5+ vs 10 hit
15 LL), the report and fire lines show it; Done/Done through end report into round 1 movement. Spectator mode
unchanged.

Flaky test noted: `PlayerSeatViewTest` once stalled before movement in a full-suite run (passes alone and in
three later full runs). It now acknowledges phases through the `done` command (the product path) instead of an
in-process listener, and prints per-phase done flags if it ever stalls again.

## C5 — cross-play verification

Plan: one seat from a Java client, one from the HTML5 client, on the same gateway server, through a full game; fix
what the seats-by-name / human-game path needs; document the exact repro.

What was run:
1. **Automated full game** — `CrossPlayTest`: real server + gateway; Blue is taken *by name over TCP* by a Java
   client (Princess `BotClient`, a `megamek.client.Client` sending the same packets as the Swing client); Red is a
   WebSocket browser seat playing with exactly the Orders UI's commands (envelope → move towards the enemy facing it,
   fire every weapon with a to-hit number, likeliest physical attack, `pass`, Done). The game is played **to
   victory** (first run: 5 rounds, 12 browser orders, the Java client's Marauder won); every view (browser seat,
   spectator) reports the same winner; the browser saw the Java client's 'Mek move and the Java client's own game
   followed. Summary written to `build/crossplay-summary.txt`. ~6–20 s.
2. **Live, separate JVMs** — gateway server (`GatewayTestCloseDuel.mms`, no bots) + `runJavaSeat` (new
   `JavaSeatMain`: Princess in its own JVM taking a seat by name) as Blue + the in-app browser as Red playing by real
   clicks: Red planned and moved; the Java client moved; Red fired six weapons (engine to-hit 5+/7+), the Java client
   fired five back (PPC hits for 10); the browser seat's own view showed both sides' attacks with the right ids.
3. **The real Swing client** — `./gradlew :megamek:run --args='-client -server 127.0.0.1 -port 2346 -player_name "Blue Team"'`
   took Blue's seat on the gateway's server as a human player (not ghost, not bot); the browser joined Red, pressed
   Done through the report phases, and then showed "movement — waiting for Blue Team" (the Swing client's turn).
   Playing the Swing side needs a person at the window (no desktop automation here).

Fixes:
- Nothing in the seats-by-name path needed fixing: a Java client taking a ghost seat by name works with the gateway
  attached, alongside browser seats. (The documented flag is `-player_name`, not `-playername`; the first attempt failed
  on that.)
- Victory banner: Princess disconnects as soon as the game ends, so the winners' names were gone from the victory
  frame (`winners: []`, team 3 only). The client now names the winning team from players seen earlier in the same
  game (`victory.ts`, tested).
- Players panel / header: the acting player is only marked during turn phases (the engine leaves the last turn set).

## C6 — robustness, engine fixes & polish

Plan: the engine-side locking race (`Server.disconnected`), reconnect/resume into a running game, a replay buffer and
scrubber, performance, and unit icons only after a `LICENSE.assets` review.

**Engine fixes (`megamek/src/megamek/server/`)** — engine tests: `megamek.server.*` + `ScenarioGameRunnerTest`,
127 classes, 1,055 tests, 0 failures.
- `Server.disconnected(Player)` now runs under `serverLock` (then `GAME_LOCK`, the packet pump's order). It ran on the
  disconnecting connection's thread and could end a phase while the pump handled a packet — the round-1 stray phase
  seen after `--loop` restarts.
- The "handled immediately" packets (`CLIENT_NAME`, `CLIENT_VERSIONS`, `CHAT`, `CLOSE_CONNECTION`) ran on connection
  threads **without any lock**, concurrently with the pump: a player (re)joining mid-phase (a browser seat, a Java
  client) or a chat command (`/victory`) raced the game. They now take `serverLock` too.
- **Lost wake-up in the packet pump:** it checked `packetQueue.isEmpty()` outside the monitor and then waited; a packet
  queued in between (its `notifyAll` hitting nobody) stayed unprocessed until some other packet arrived. When every
  player is waiting on the server, nothing else arrives and the game stalls — exactly the intermittent
  `PlayerSeatViewTest` stall ("all players done, phase not advancing"). The wait now re-checks the queue under the
  monitor. Not reproduced in the full suite since (5 runs).
- `AutosaveService`: a second autosave of the same round within the same second looped forever on the taken name,
  holding the server lock. Names get a `-2`, `-3`… suffix instead (`AutosaveServiceTest`).

**Reconnect / resume:** the client reconnects with backoff and resumes its seat with the stored token (seat kept 120 s
by default); a token from a restarted gateway (`bad-token`) falls back to `?seat=`; pending requests are cancelled on
disconnect. Verified live with `mmDebug.dropConnection()` against a Java seat: the seat resumed straight into "Your
turn — movement". Java clients reconnect through MegaMek's own ghost-seat mechanism.

**Replay buffer + scrubber:** every received state of the current game is kept (`ReplayBuffer`, 600 frames, reset on
a new game id). A range control in the header (and ← / →, L for live) shows any past frame with a "Replay · R0 · end
report" banner; live frames keep arriving and the Orders panel keeps following the live game (replayed frames never
reach the play controller). Verified live after a round against the Java seat.

**Performance (measured, nothing needed):** client render 0.26 ms average / 0.4 ms p95 / 1.1 ms max per frame over
the replay buffer; 7.5 KB per state frame raw (board frames separate since C1); ~3 MB JS heap; the board bitmap is
rendered once per map. Gateway: hashed assets now `Cache-Control: public, max-age=31536000, immutable`, `/` served as
`text/html;charset=utf-8` (both from the spectator report's small fixes; `GatewayServerTest` checks them).

**Unit icons: not bundled.** `LICENSE.assets` (and mm-data's LICENSE) is CC-BY-NC-SA-4.0, while the top-level
`LICENSE` prose says CC-BY-NC-4.0 in one place; the non-commercial clause depends on how the platform will be
operated (the Solaris VII plans mention hosting); and mm-data's image folders carry no per-file credits. That is not
"clearly cleared" for shipping art in a web client, so the glyph tokens stay. Open question for you: confirm the
platform is non-commercial and how attribution should appear, or get the MegaMek team's go-ahead; then serving icons
from the operator's own mm-data at runtime (not bundled) is a small change.

**Cross-play stalemate:** two crippled 'Meks can stalemate (seen once: 75 rounds); `CrossPlayTest` ends such a game
after 20 rounds with the engine's own `/victory` command, as the looping bot server does, and says so in its summary.

## Integration I3 — unit art (protocol `mm-spectator/0.6`)

- The platform is non-commercial, which satisfies the art's CC BY-NC-SA 4.0 NC clause, so the C6 "glyphs only"
  hold is lifted. Licence handling is in `README.md` (this directory) and the note at the end of `LICENSE.assets`.
- The gateway picks icons with the engine's `MekTileset` (mekset.txt rules), so a unit looks as in the Java client;
  icons are served from the operator's mm-data at runtime, allowlisted to resolved files. `UnitView.icon` is a URL
  path; the client builds the gateway's HTTP origin from its socket URL, so `?ws=` against another gateway works.
- Drawing: the greyscale icon is multiplied over the owner-coloured disc (MegaMek's subtractive tint), clipped to the
  token, upright (facing stays the wedge). Glyph until the image has loaded, and forever if it fails.
- Attribution: shown on the board (top right) whenever `hello.unitArt` is true, linking the license and the
  gateway's `/art/credits` page.

---

# UX clarity pass (branch `feature/web-client-ux`)

Roadmap U1–U5: phase guidance strip → help & controls panel → action affordances → first-visit coach marks →
accessibility and docs. Presentation only: no engine, gateway or wire change (`protocol.ts`, `Commands.java`,
`ViewModel.java`, `Frames.java` untouched); every message is driven by state the client already had.

## U1 — guidance strip
- `src/guide/guidance.ts` is the one place the strip's wording lives (`GUIDE_TEXT`, plus `PHASE_ACTION` for
  "Waiting for X to <action>…"). `guidanceFor(input)` is pure: connection status, the live state frame (phase, acting
  player, done flags, victory), the seat, the order mode from `orders.ts` and the controller's planning step →
  `{tone, label, segments}`.
- **Copy markup** (`src/guide/markup.ts`): `[Key]` key cap, `**bold**`, `{var}`; vars are filled after tokenising, so
  a player called `**x**` is shown verbatim, never as markup.
- **Plan step** (`PlanStep` in `orders.ts`, `PlayController.step`): the controller's own planning state — which
  unit, hex or target has been chosen. Not a rule; the server still validates everything. The controller now calls
  `host.changed()` after each render so the strip follows async plan replies.
- **Deployment, found live:** the Solaris bouts (MMS `deploy: N/S`, no positions) have no deployment phase — under the
  core rules units walk on during the first movement phase. That walk-on step (`pick-entry`) now gets the same
  instruction as a deployment phase ("Place your 'Mech — click a highlighted hex in your deployment zone, press R to
  turn it, Enter to confirm."), and **Enter now confirms it**: with an entry hex and no destination, Enter enters and
  stops there (what the Orders panel's existing **Enter only** button sends). Deployment hexes are drawn brighter and
  outlined, since they are what the player is told to click.
- **Bug fixed on the way:** Enter in movement with only a *hover* preview (nothing clicked) sent the move without a
  destination — i.e. "stand still". Enter now needs a clicked destination, as the Move button always did.
- Enter / Done in a phase the web client has no orders for (`pass` mode) now passes (it did nothing).
- The header's "Your turn" badge is replaced by the strip's chip; the board gets a yellow frame on your turn and the
  strip flashes once when the turn starts (no audio). `prefers-reduced-motion` turns the animations off.
- Tests (`test/guidance.test.ts`): the markup, every phase/step message, waiting/spectator/replay/connection/victory
  lines, and a sweep over every phase × mode × step × role that no message is empty or has an unfilled `{var}`.

## U2 — help & controls panel
- **One registry** (`src/guide/controls.ts`): every control as `{id, groups, keys?, sameKeys?, mouse?, does}`, plus
  `GROUPS` (section titles and "what each phase is for"). The help panel renders it, and **main.ts binds the keyboard
  from it**: `keyAction(e)` maps a press to a control id, and the handler table is typed
  `Record<KeyAction, …>` where `KeyAction` is derived from the registry's keyed entries — a key with no handler, or a
  handler with no registry entry, fails `tsc`. The old if/else key chain is gone; every key it handled maps the same
  (a test pins each one).
- `sameKeys` lets a phase show its commit/undo keys ("Enter or **Done** or **Move**") by pointing at `confirm` /
  `cancel`, without a second binding. The array order is the order rows appear in each section, so deployment and
  movement entries are interleaved to read in play order in both (pinned by a test).
- Key notation: "R", "Shift+R", "Esc", "Space", "←"… Shift+letter tries a `Shift+X` binding first, then the plain
  letter (Shift+L is still L); shift is ignored for symbols, so `?` works on any layout that types it.
- **Panel** (`src/guide/helpPanel.ts`): non-modal (`role="dialog"`, `aria-modal="false"`) over the right of the board,
  so a player can try a key while reading. "? Help" in the strip, or `?` / `H`; Esc closes it before it would drop a
  plan. Opens at the current phase's section, marked "now". Full-screen at phone width.
- **Focus, found live:** after Esc the focus returned to the ? button, so the next Enter reopened help instead of
  confirming the move. Now focus goes back to whatever opened the panel (nothing, when a key did); strip buttons don't
  take focus on a mouse click (toolbar pattern); clicking the board blurs any focused button; and Enter/Space are left
  to a button only when it was reached by keyboard (`:focus-visible`). Enter handled by the game also
  `preventDefault`s, so a mouse-focused header button (zoom, Live…) is no longer clicked by the same Enter.
- Tests: `test/controls.test.ts` (unique ids and keys, sections, borrowed keys, every old key, `?`/H, phase→section)
  and `test/helpPanel.test.ts` (happy-dom: every section and row with its key caps, play order, toggle + aria-expanded
  + focus, "now" marker, tour button). `happy-dom` is a dev dependency only (vitest environment for these files).

## U3 — action affordances and waiting states
- The strip carries **Undo · Done · Leave game · ? Help**. `src/guide/actions.ts` (pure) decides for each whether it
  is shown and enabled, a short hint after the label ("Done · move", "Done · fire 3", "Done · next") and a tooltip:
  what it does now, or why it can't be used ("Not your turn — waiting for Princess.", "Click a highlighted hex to
  place Wolverine WVR-6R first.", "orders already sent can't be taken back").
- **Done is Enter, Undo is Esc** — the buttons call `play.confirm()` / `play.cancel()`, and the rules for enabling
  them mirror those methods exactly (Done ⇔ `confirm` would send; Undo ⇔ `canUndo`). `test/controller.test.ts`
  drives the real `PlayController` (happy-dom, fake request channel) through deployment, movement (preview vs
  clicked path, illegal path, turning), walk-on entry, firing (untick/retick) and report/pass phases, and at each step
  checks that Done is enabled exactly when Enter sends an order.
- **Leave game** reuses existing paths only: with a launcher (`?return=`) it is that link; seated without one it is
  the seat's own `leave` (now `SeatPanel.leave()`, also used by the header's Leave); a spectator without a launcher
  has nothing to leave, so it is hidden. No confirmation dialog: leaving a seat is reversible (Play as), like the
  header's Leave.
- Disabled actions use `aria-disabled` + a no-op click instead of `disabled`, so they stay focusable and their
  tooltip still shows on hover (disabled buttons get no mouse events in some browsers) and is read as a description.
- Spectators see no Undo/Done (nothing to act on); report phases show "Done · next" and Undo greyed.
- **Controller fix:** clicking a different hex from the one being previewed briefly kept the preview's path as the
  plan (Enter in that instant moved along it to the clicked hex with no matching plan). The plan is now dropped unless
  it ends on the clicked hex.

## U4 — first-visit coach marks
- `src/guide/coachMarks.ts`: numbered rings round the four things a new player needs — (1) the guidance strip,
  (2) the board, (3) the Orders panel (or, watching, the **Play as** picker, or the side panels when no seat is
  open), (4) the **? Help** button — and one dialog card (`role="dialog"`, `aria-modal`) explaining them, with
  "Don't show this again" (ticked by default) and **Got it**. One card instead of four floating bubbles: bubbles
  next to the strip, the Orders panel and the help button collided at common widths, and a centred card reads the
  same on a phone.
- **Show once:** `autoShowTour(search, storage)` — not if `localStorage["mm.tour.seen"] === "1"`, never with
  `?tour=0` (launchers, scripted checks). Every storage access is in try/catch: with storage blocked or missing the
  tour shows once per page load and the client works as before. Re-openable from the help panel ("Show the intro tour
  again").
- Shown ~0.7 s after the first live state with a board, so a `?seat=` join has settled the layout; rings are
  re-measured on resize and on every guidance refresh (the marks are asked for again, so the orders ring follows a
  seat change).
- Keys: the card owns them while open (Esc = Got it, Tab cycles its two controls); the game's key handler ignores
  everything while the tour is open and any key the card already handled (`defaultPrevented`), so the tour's Esc can't
  also drop a plan. Clicks on the dimmed page don't take focus off the card.
- Tests (`test/coachMarks.test.ts`, happy-dom): show-once with a memory storage, `?tour=0`, blocked storage (throwing
  get/set) and no storage; the card's items and rings (positions from stubbed layout boxes), Got it remembering only
  when ticked, Esc, re-show, Tab trap, a mark without a target.

## U5 — accessibility, polish, docs
- **Keyboard:** focus order is header → strip (Undo, Done, Leave game, ? Help) → board buttons → side panels, all in
  DOM order (no `tabindex` games). Visible `:focus-visible` rings on buttons, links and inputs. Disabled strip actions
  stay focusable (`aria-disabled`) so their reason is reachable. `aria-keyshortcuts` on Undo (Escape), Done (Enter)
  and Help (? H). The board itself is still mouse-only (no hex cursor) — noted as a next step.
- **ARIA:** the strip is a labelled region whose chip + sentence form one polite live region (announced once per
  change; the DOM is untouched when nothing changed); help is a labelled non-modal dialog toggled by an
  `aria-expanded`/`aria-controls` button; the tour is a modal dialog with `aria-describedby` on its list.
- **Contrast:** the client has one (dark) treatment — `color-scheme: dark`, no light theme exists. Every colour pair
  this pass added was measured against WCAG 2 AA: lowest 5.10:1 (the alert chip), body copy 9–12:1, disabled actions
  5.70:1. `forced-colors: active` (Windows high contrast) keeps chips, key caps, disabled actions and the tour's rings
  visible with system colours; `prefers-reduced-motion` turns off the pulse and flash.
- **Phone width, found live:** the header's playback bar did not wrap and forced ~430 px on a 375 px phone (older
  than this pass, but the player guide promises phone width). It wraps now; the page is exactly 375 px wide. The
  strip wraps under its sentence, help is full screen, the tour card fits.
- **Tour fix:** spectators were told about Done/Undo, and were offered "Play as" whenever the seat area had any text
  (including "no open seats"). Watching now gets its own line 1, and "Play as" only when a seat is actually open.
- **Docs:** a "Player guide" section in `megamek/gateway/README.md` mirrors the in-app help section by section, with
  the touch note. `test/playerGuide.test.ts` fails if a help section is missing, a bound key isn't named, or a
  phase's "what it's for" sentence differs from the in-app one.

---

# Battlefield readout + player actions (branch `feature/web-client-play`, protocol `mm-spectator/0.8`)

Roadmap B1–B4 (readouts: wire additions + display) and A1–A6 (player actions through the engine). Unlike the UX
pass this run extends the wire contract — additively, in Java↔TS lockstep — and every order is still a packet the
Java client would send, validated by the server.

## B1 — damage by location
- `UnitView.locations: LocationView[]` (`abbr`, `name`, `armor`/`armorMax`, `rear`/`rearMax` — null without rear
  armor — `internal`/`internalMax`, `destroyed`), in the engine's location order. Locations with neither armor nor
  structure (a vehicle's body) are left out; the engine's negative armor states (`IArmorState` NA −1, DOOMED −2,
  DESTROYED −3) read 0, and doomed/destroyed/blown-off locations are marked `destroyed`.
- Protocol bumped to `mm-spectator/0.8` here (one bump for the run). Additive: the client reads
  `unit.locations ?? []`, so an older gateway's frame still renders (tested).
- `tools/capture-sample.mjs` records a matching `board` + `state` pair (first `firing_report` of round ≥ 3 with a hit)
  from a live bot game into `docs/`, so the contract test's samples carry every new field with real values. The
  captured Rifleman: RT 5/15 (rear 2), RA 5/15, LL 2/12 — per-location armor sums to its 90 total.
- Display (`src/readout/locations.ts`): a paper doll for biped / quad / tripod 'Meks (left on the left, as MegaMek's
  unit display and the record sheet), a list for anything else; cells show armor, rear (`r4`), structure (`IS 14`),
  coloured green → amber → orange → red (structure hit) → grey struck through (destroyed). In the selected-unit panel
  and in a hover card over the board (hover any unit, no selection needed). Cells can be buttons (`pick`), which A3
  uses for aimed shots.
- Gotcha found live: the placeholder cells were called `.empty`, which the board's "no game state" overlay already
  uses (absolute, full size), so the doll collapsed into a flowing grid. Renamed `.void`.

## B2 — initiative and turn order
- `State.turns: TurnView[]` (`playerId`, `unitId` for a unit-specific turn) is the engine's turn list for the phase
  (`Game.getTurnsList()`; the server sends it unfiltered to every client, so a seat's copy has it too), `turnIndex`
  the turn being played, `initiative: InitiativeView[]` the round's rolls ranked (rank 1 won; the engine gives turns
  to the lowest roll first). All optional (NON_NULL): older frames lack them and the client shows nothing extra.
- **Individual initiative, found live:** the Solaris bouts run with `individual_initiative`, so turns are per unit
  and the team rolls are empty. `InitiativeView.unitId` carries per-unit rolls (`Entity.getInitiative()`), including
  the pilot-line modifiers the gateway applies ("8[9+-1 (-1 Crew)]").
- Ranking compares rolls roll by roll (tie-breaks append rolls), as `InitiativeRoll.compareTo` does; the summary
  shows the deciding roll.
- Display: a banner over the board at the start of the initiative report and each turn phase ("Round 1 · initiative
  report — Shadow Hawk SHD-2H (Starlight Racers) won initiative (8 vs 7) — Wolverine WVR-6R (Blackhearts) moves
  first"), 6 s; `init N ★` tags in the Players panel; a turn-order row of owner-coloured chips (played dimmed, current
  ringed). The guidance strip gains a second line from `turnOutlook()`: "2 of your units still to move this phase.",
  "You move next.", "You move after Starlight Racers.", "Your units are done for this phase." (`GUIDE_TEXT.order`).

## B3 — heat readout
- `UnitView.heatCapacity` (the heat the unit sinks per turn — `getHeatCapacityWithWater()`, what the end phase
  dissipates; null when it tracks no heat) and `heatBuildup` (heat built up so far this round: movement, declared
  fire). `WeaponOption.heat` = `WeaponMounted.getCurrentHeat()` (modes, rate of fire, quirks) — checked live in
  `SeatCommandTest` (Medium Laser 3, Large Laser 8, PPC 10, AC/5 1).
- **The heat scale is display data, not engine data.** The server's thresholds are hardcoded in `HeatResolver`
  (only `HeatShutdownTargets.FIRST_SHUTDOWN_HEAT` is a constant), and the Java client shows its own text table
  (`HeatEffects`, messages.properties). The web client does the same: `HEAT_SCALE` in `src/readout/heat.ts`
  (MP −1 per 5; +1 to-hit at 8/13/17/24; shutdown rolls from 14, +2 every 4; ammo rolls at 19/23/28; automatic
  shutdown at 30), tested against those numbers. The TacOps extended scale is not drawn.
- Gauge: 0–30 with zones and ticks at 14/19/30, current heat, a marker for the projection "heat + buildup + planned
  − sinks" (an estimate; water, engine hits etc. are the engine's), the effects in force now, and a warning when the
  projection reaches a shutdown or ammo roll. In the unit panel, and in the firing panel where "planned" is the sum of
  the ticked weapons' heat; the weapon table gains a Heat column (and column headers).

## B4 — critical events and lasting damage
- `UnitView.crits: CritView[]` (`kind`, `location`, `name`, `hits`): lasting critical damage read from the unit's
  critical slots and status — a 'Mek's engine/gyro/sensors/life-support/cockpit hits
  (`getHitCriticalSlots`, which includes this phase's hits), damaged actuators by location (system ids 7–14, named
  with `getSystemName`), destroyed and jammed weapons, and a vehicle's motive/immobile/turret-locked/sensor/engine/crew
  damage. Equipment in a location that is gone is left out (the doll shows the location destroyed).
- `State.events: EventView[]` (`round`, `index`, `kind`, `unitId`, `text`): the current round's critical events, read
  from the engine's reports by message id in the new `EventExtractor` (6225 crit, 6120/6330 limb, 6115 section, 6390
  ammo, 5055/5056 shutdown, 5045 startup, 6025 pilot hit, 6032 unconscious, 6031 conscious, 6026/6027/5080/6190 pilot
  killed, 6365 destroyed, vehicle crew/turret/motive; rolls 5060/5050/6030/6029 count only on the outcome the engine
  rendered). The crit chain carries no unit markup and a seat's copy has no report subjects, so an event belongs to
  the unit named last before it (the damage line) — tested with real `Report`s and a subject-less copy.
- Display (`src/readout/alerts.ts`): new events of the live game become cards over the board (red: destroyed, ammo,
  pilot killed, 10 s; orange: crits, limbs, shutdown, pilot hit; blue: restart, consciousness), at most four; the
  first frame of a game records what is already there without alerting, and replayed frames never alert. Lasting
  damage shows as chips in the unit panel ("RA +PPC ✕", "Engine ×2", "LA Lower Arm", "AC/5 jammed") and as a "⚠N"
  badge on the unit's list row.
- Verified live against looping bot games: 29 alerts in ~90 s ("Critical hit — Marauder MAD-3R: CRITICAL HIT on
  Shoulder", "Limb blown off", "Unit destroyed … by ejection"). The contract samples were re-captured with
  `capture-sample.mjs … events` so they carry real crits and events.

## A1 — step-by-step movement
- **No new command:** `moveOptions`, `planMove` and `move` take an optional `steps` list — the engine's step types in
  lower case, applied in order with `MovePath.addStep` exactly as the Java client's step keys add them; a `to` hex
  then extends the path from where the steps end (`findPathTo` from the path's end, as `MovementDisplay.extendPathTo`).
  The gateway allows the ground steps (`forwards`, `backwards`, `turn_left/right`, the four laterals, and — for A4/A6 —
  `go_prone`, `get_up`, `careful_stand`, `hull_down`, `unjam_rac`); anything else is `bad-request`. The whole path is
  still one `MovePath` the server validates.
- `MovePlan` gains `maxMp` (`MovePath.getMaxMP()`: MP left = maxMp − mpUsed) and `rolls` (the piloting rolls the
  path calls for, `SharedUtility.getPSRList` on a copy — it clips the path it checks, as the Java client knows).
- **Fidelity fix:** `move` now `clipToPossible()`s the path before sending, as `MovementDisplay.ready()` does (the
  research found the gateway skipped it). The existing seat tests still pass.
- Client: **W** step forward, **S** step back, **R / Shift+R** a turn step when no hex is planned (with a planned hex
  they still turn its final facing), **Backspace** takes the last step (or the clicked leg) back; Orders has ↑ Step,
  ↓ Back, ↶ ↷ and ⌫ buttons and shows "1512 facing SW · 3 of 6 MP · 3 left" plus any piloting roll after every
  step; the envelope is recomputed from where the steps end. A clicked hex extends from the stepped end; a step after
  a clicked leg makes that leg part of the path ("walk there, then turn and step on"). Hover previews are off while
  stepping, so the plan on show is always what Enter sends.
- New plan steps `stepped` / `stepped-illegal` with their sentences, Done meaning ("Done · move") and registry lines
  (W, S, Backspace — the player guide names them, its test checks).
- Live (`PlayActionsLiveTest.stepByStepMovementWithAMidPathStop`): forward/turn/forward compiled like a Java-built
  `MovePath` (end, facing, 1 MP per step), a click leg from the stepped end, a smaller envelope after two steps, a
  refused `start_jump`, and a two-step move with a mid-path stop applied by the server exactly there. Also played by
  hand: W W R Enter moved the Rifleman to 1512 facing SW.

## A2 — torso twist / arm flip
- `planAttack` takes `twist` (a facing) and `flipArms`; the gateway applies them to the seat's copy of the unit while
  the engine computes to-hit (`setSecondaryFacing(f, false)`, `setArmsFlipped(b, false)`), then restores facing and
  arms — the Java firing display previews the same way on its own copy. (`setSecondaryFacing` in the firing phase also
  marks the unit as twisted this phase; the Java client leaves that marker too, and the server's next entity update
  replaces the copy, so it is mirrored rather than undone.)
- The `attackPlan` reply adds `secondaryFacing`, `twists` (valid torso facings now: `!getAlreadyTwisted() &&
  canChangeSecondaryFacing() && crew active`, then `isValidSecondaryFacing`), `canFlipArms`, `armsFlipped`, and `arc`
  — the hexes in the forward arc of the (previewed) torso facing, from `ComputeArc.isInArc(…, ARC_FORWARD)`.
- `fire` takes `flipArms` (a `FlipArmsAction`, before the weapon attacks, as the Java client orders them); `twist`
  was already on the wire (C3) but the client never sent it.
- Client: a Torso row in the firing panel — ↶ Twist / Ahead / Twist ↷ (only the facings the engine allows) and Flip
  arms — re-asks for the numbers; the board tints the forward arc; Fire / Enter sends the twist or flip with the
  attack. Live: Flip arms turned the Rifleman's four arm weapons "Impossible" against a target ahead (the torso lasers
  stayed 6+); firing twisted right left the engine's Rifleman facing S with its torso SW.
- Found on the way: a gateway JVM left running while the classes were rebuilt threw `NoSuchMethodError` on the
  changed `AttackPlan` record (an `Error`, not caught as a failed request, so the browser timed out). Only a dev-loop
  hazard: restart the gateway after rebuilding.

## A3 — aimed and called shots
- `planAttack` / `fire` take `aimAt` (a target location abbreviation) and `called` (`high`, `low`, `left`, `right`).
- **Aiming mode** as `AimedShotHandler.setAimingMode`: battle armor never; a targeting computer in aimed mode against
  a 'Mek, vehicle or battle armor → `targeting-computer`; an immobile 'Mek or vehicle (shut down, pilot out, ...) or a
  building/gun emplacement → `immobile`; else `none`. **Aimable locations** mirror `createEnabledMask`: all of the
  target's locations but a vehicle's body, a missing turret and (standard vehicles) the hidden side, a battle-armor
  squad slot, a 'Mek's locations hidden by the partial cover of the first weapon's to-hit data, and the head for a
  targeting computer. Large support / super-heavy vehicles keep all sides here (the Java client hides some) — noted.
- Per weapon `aimable` = `Compute.allowAimedShotWith(weapon, mode)`; the preview uses the engine's aiming `toHit`
  overload; `fire` sets `setAimedLocation` / `setAimingMode` on exactly those weapons (as `FiringDisplay.fire`).
- **Called shots** are a weapon setting, not an action field: the preview sets the call on the seat copy's weapons
  and puts it back; `fire` sets it and sends `sendCalledShotChange` for each fired weapon before the attack (the
  server doesn't echo it). `calls` = the option is on and `CalledShot.isValid(target)` (high/low only against 'Meks).
- Client: an **Aim** row with the target's B1 paper doll — only aimable cells are buttons, the chosen one ringed,
  aimable weapons ✓'d — and a **Call** row (High / Low / Left / Right / No call); aiming and calling are exclusive.
- Live tests: against a shut-down Marauder the plan is `immobile` with HD and CT aimable, head-aimed numbers rise
  (immobile bonus traded for the head penalty) and the engine resolved the fired shot at exactly the planned number;
  with the TacOps option, every weapon's called-high number is +3 and the engine resolved it at that number. Not
  played by hand: the dev gateway can't start with a shut-down target or the option set.

## A4 — unjam, weapon modes and ammunition
- **Unjam** is a movement-phase step in MegaMek, not an action: `unjam_rac` (already allowed by A1's `steps`)
  appended to the path, sent at once — the Java client's Unjam button. `moveEnvelope.canUnjam` = `canUnjamRAC()`
  (a jammed rotary AC; jammed Ultra/standard ACs only with the unjam-UAC option *and* a rules module where UACs can
  jam — this fork's core module says they can't) and not jumping. The server turns the step into an unjam attempt
  resolved after the firing phase.
- **Modes**: new command `setMode {unitId, weaponId, mode}` — the mode by name from the weapon's `modes` (the
  mount's own list, as the Java mode menu reads it), applied to the seat's copy (`setMode(i)`) then
  `sendModeChange`, exactly as `FiringDisplay.changeMode` (the server doesn't echo mode changes). A mode that can't
  switch at once takes effect next round, as the engine decides.
- **Ammo**: new command `setAmmo {unitId, weaponId, ammoId}` — one of the weapon's `ammo` choices (usable bins of the
  weapon's ammo type and rack size the engine lets it switch to, as the Java weapon panel filters them), loaded in the
  seat's copy (`loadWeapon`) then `sendAmmoChange` with the bin's carrier.
- `WeaponOption` adds `modes`, `mode`, `ammo: AmmoChoice[]` (`ammoId`, `name`, `shots`), `ammoId`, `jammed`.
- Client: mode and ammo menus in a weapon's row (only with a real choice) that send the change and re-ask for the
  numbers; a "jammed" tag; an **Unjam** button in Orders when the envelope allows it.
- New test scenario `GatewayTestWeapons.mms`: Rifleman RFL-8D (two rotary AC/5s) vs Enforcer ENF-5D (LB 10-X with
  slug and cluster bins).
- Found on the way: `Mounted.setJammed(true)` only marks a jam *this phase*; `setJammedImmediately` jams it (the
  tests jam a rotary AC on the server and in the seat's copy, as a jam in play would leave them).
- Live tests: a rotary AC switched to another rate of fire (the engine's heat changes; the server's weapon follows;
  an unknown mode is `bad-request`), the LB 10-X reloaded from its other bin (the server's weapon follows), and a
  jammed rotary AC offered and sent for unjamming (the server marks the unit as unjamming). By hand vs Princess: the
  left RAC to 6-shot → its heat 1 → 6.

## A5 — charge, death from above, club, push
- **Charge and death from above are movement-phase declarations** in MegaMek: `planMove` / `move` take `attack`
  (`charge` | `dfa`) and `targetId`. The gateway builds the path as `MovementDisplay` does — the path finder extends
  to the target's hex with the CHARGE / DFA step type (a DFA jumps: START_JUMP first), the last step is swapped for
  that step if the finder ended with another, and the target is put on the step (`MoveStep.setTarget`); the server
  builds the attack from it. `movePlan.attack` (`MoveAttack`: kind, target, to-hit / text / reason, damage dealt,
  damage taken) is the engine's preview — `ChargeAttackAction.toHit(game, path)` / `DfaAttackAction.toHit`, on a copy
  of the path because they compile and clip it — with `getDamageFor` / `getDamageTakenBy` (TacOps charge damage
  option honoured).
- **Club**: `planPhysical` offers `club` when the unit carries one (`getClubs()`, first club; uncalled blow, no
  two-handed swing — the Java client's choices beyond that are backlog), to-hit and damage from `ClubAttackAction`;
  `physical` sends a `ClubAttackAction`. **Push** was already there.
- **Fidelity fix:** `punch-both` now sends one `PunchAttackAction.BOTH`, as the Java client's Punch button does (the
  server splits it); it sent a LEFT and a RIGHT action.
- Client: **Charge** and (with jump jets) **DFA** buttons in Orders; then click an enemy; the plan line shows "Charge
  Shadow Hawk SHD-2H: 7+ · deals 22 · takes 6" or the engine's reason ("Target must be done with movement"); Charge! /
  Jump! / Enter / Done moves and declares it. New plan steps `melee-target` / `melee-planned` / `melee-illegal` with
  their sentences and Done meaning ("Done · attack").
- Found live: the engine only allows a charge at a unit that has finished moving, and DFA range is jump MP — the live
  tests let the first unit stand still and have the second (3 hexes away) make the attack. New test scenarios
  `GatewayTestJumpers.mms` (Wolverine vs Shadow Hawk) and `GatewayTestClub.mms` (Hatchetman vs Marauder).
- Live tests: charge and DFA previews from the engine (to-hit, damage dealt and taken, the path ending with the
  attack step) and the server marking the unit charging / making a DFA; the Hatchetman offered club (9 damage, a
  fifth of 45 tons) and push, and the engine's physical report naming the hatchet attack. Not played by hand (it needs
  the opponent to move first).

## A6 — stance: prone, stand up, hull down
- No new command: going prone, standing up (or a careful stand) and going hull down are the engine's movement steps
  (`go_prone`, `get_up`, `careful_stand`, `hull_down`), already allowed by A1's `steps`; the engine counts their MP
  and the piloting roll standing up calls for (in `movePlan.mpUsed` / `rolls`), and the server validates them.
- `moveEnvelope.stances`: the stance steps `MovementDisplay.updateProneButtons` would enable, judged where the path
  ends (`getFinalProne` / `getFinalHullDown`): prone → stand up (+ careful stand with the TacOps option and more than
  2 walking MP) and hull down; hull down → stand up (unless the 'Mek can't from there) and go prone; standing → go
  prone ('Meks) and hull down when `canGoHullDown()` (for 'Meks the TacOps hull-down option and sound legs/gyro). A
  vehicle's fortified-hex check is left to its own `canGoHullDown` and the server.
- `UnitView.hullDown` (0.8): shown as a "hull down" status flag.
- Client: stance buttons in Orders (Go prone / Stand up / Careful stand / Hull down — only those offered); standing up
  starts the path afresh unless it follows a hull-down step, as the Java client's Get Up button does; the plan line
  and "Piloting roll 5: getting up" follow.
- Live test: with the hull-down option, a standing 'Mek is offered go prone and hull down; prone costs 1 MP and the
  server makes it prone; the envelope from a prone step offers stand up; next round standing up costs 2 MP and lists a
  piloting roll, and the engine plays the move (stand or fall is the dice's). The contract samples were re-captured:
  this capture has a Marauder ammo explosion (crit, ammo, pilot hit, destroyed, limb, sections) and its ejected
  pilot; the client tests now follow whatever the capture holds instead of pinning one capture's numbers.

## Minefields + secondary-target to-hit (branch `feature/web-client-mines`, protocol `mm-spectator/0.9`)

### M1 — secondary-target to-hit (split fire)
- **Why a contract change after all:** the brief expected none, but the web client could only fire at *one* target per
  turn (`fire` sent everything at once and ended the turn), so there were never "already declared attacks" for the
  preview to count. The fix needed the Java firing display's queue: hold weapons at a target, pick another, then
  send them all. Protocol bumped to `0.9` here (one bump for the run).
- **Stateless queue:** the browser holds the declared attacks and sends them with every `planAttack` and with `fire`
  (`declared: DeclaredFire[]` — `targetId`, `weaponIds`, `aimAt?`, `called?`), the same way twist and aim already
  travel. The gateway keeps no per-seat staging, so nothing can go stale across server updates or reconnects.
- **planAttack** adds the declared attacks to the seat's game with `game.addAction`, in the order `fire` will send
  them, and marks their weapons as fired this round (both as `FiringDisplay.fire` does), computes the weapons' to-hit
  as before, then takes them out again. The engine's `Compute.getSecondaryTargetMod` does the rest: the secondary
  modifier and the choice of primary target (the first target in the forward arc; a target ahead beats one to the side
  even when it was declared second). A preview leaves the seat's game exactly as it was (tested).
- **`attackPlan.targets: TargetRole[]`** (`targetId`, `primary`, `modifier`, `reason`): every target of the
  declaration with the engine's role, from `getSecondaryTargetMod` with all the declared attacks plus one at the
  planned target in the game (the modifier depends only on the targets, so one stand-in attack is enough; it is not
  in the game while the weapons' numbers are computed, so solo-attack checks are unaffected).
- **fire** sends the declared attacks with the current target's, ordered as `FiringDisplay.ready` does: attacks at
  targets in the forward arc (of the torso facing fired with) first, then the others, each in declaration order.
- **The modifier is the rules module's**, not a constant: this fork's core module makes a secondary target +1 in the
  forward arc *and* outside it (`CoreRulesTarget.getSecondaryArcModifier()` = 1); Total Warfare makes it +2 outside.
  Found by the live test, which now reads it from `Game.rulesManager`; the UI copy names no number.
- Client: **T** / **+ Target** holds the ticked weapons (with their aim or call) and drops the current target; the
  held targets get a dashed orange ring and a "Held · Marauder — 2 weapons · primary target" row with ✕; the target
  line says "· primary target" or "· secondary target +1" once there are two targets; Fire / Done sends everything
  ("Fire 3" counts held weapons; the heat projection too). Clicking a held target brings it back to the table with its
  weapons ticked. Esc takes back the current target first, then the last held one. New `PlanStep` `held`, its
  sentence, its Done meaning ("Done · fire N") and the `fire-hold` registry line (README player guide updated).
- **Older gateways:** a 0.8 `attackPlan` has no `targets`, and a 0.8 gateway would refuse `declared` (strict
  deserialization), so **+ Target** / T is only offered when the plan carries `targets` (tested).
- Contract test: request records are the NON_NULL ones *with a `type`*; `DeclaredFire` is a NON_NULL record nested in
  requests, not a request of its own.
- Live tests (`SplitFireLiveTest`, new scenario `GatewayTestSplitFire.mms`: Rifleman facing south, Marauder and
  Shadow Hawk ahead, Wolverine to its right): with a weapon held at the Marauder every Shadow Hawk number is +1 and
  says "secondary target"; the held weapon can't fire again; the roles name the Marauder primary; both ahead, the one
  held first is primary; a side target held first loses primary to the target ahead (its numbers take the
  secondary-arc modifier); and fired as one declaration, **the server resolved every shot at the previewed number**.

### M2 — minefields
- **See them:** `State.minefields: MinefieldView[]` (`pos`, `type`, `density`, `ownerId`, `setting`) — absent when the
  game has none, so a frame without mines is byte-for-byte as before; the client reads `?? []` (an older frame renders,
  tested). **Visibility is the engine's:** a seat's frame is built from its client's game, which holds only the
  minefields the server sent that player (`SENDING_MINEFIELDS` on connect = its team's; `REVEAL_MINEFIELD` when one is
  found or set off); the spectator feed, omniscient like the rest of it, lists all. Types are the engine's eight
  (`conventional`, `command-detonated`, `vibrabomb`, `active`, `emp`, `inferno`, `tripwire`, `pitfall`).
- Board: `mineLayer.ts` draws a badge per minefield in the hex's lower left (owner colour, the type's letter, the
  density beside it close up), over the units so a unit standing in one can't hide it; the badge grows when zoomed out
  (found live: at the fit zoom 9-px badges were specks). Hover a hex: "Minefield: Vibrabomb 30, ≥50 t (Red Team)".
  Minefields carry no board id in the engine (keyed by hex), so they're drawn on the first board.
- **Effects** are the engine's: `EventExtractor` adds `mine` (2150 hit, 2155 inferno, 2160 vibrabomb, 2560 EMP,
  2580/2581 tripwire/pitfall), `mine-cleared` (2158, 2250, 2251, 2252), `mine-accident` (2255) and `mine-found` (2120,
  2163) to B4's events, so they pop up as alerts ("Minefield hit" orange, "Minefield cleared" blue).
- **Lay:** the `deploy_minefields` phase (it wasn't a turn phase in the client at all: a seat got "Done when you have
  read it", which the server's turn would ignore). New order mode `minefields`; `mineOptions` → `mineAllotment` (the
  player's counts as `DeployMinefieldDisplay.beginMyTurn` reads them, the density dialog's 30…5, the vibrabomb dialog's
  10–200 t); `layMines {minefields: LaidMine[]}` sends exactly what that display's Done sends — ground objects,
  fortifications, minefields (the turn-ender), player info — after adding each minefield to the seat's game and
  counting the allotment down, as the display does. `pass` (and a conceded seat's play-out) in this phase lays none.
- **Finding: the server does not validate laid minefields.** `TWGameManager.receiveDeployMinefields` adds whatever
  the packet holds; the limits live in the Java display. So the gateway applies the display's own limits before
  sending — the allotment per type, one minefield of a type per hex, only conventional/inferno in water (and a depth
  within the hex's), a density the dialog offers, a vibrabomb setting of 10–200 — and refuses the whole order
  (`bad-request`) otherwise. This is the one place the gateway checks rather than forwards: a browser can't send what
  a Java client's display wouldn't. Laid types: the five the brief lists; EMP, tripwire and pitfall are shown but not
  laid (the Java display's tripwire/pitfall placement check reads inverted — not mirrored).
- Client: type buttons with counts ("Conventional ×2"), a Density menu, a vibrabomb "sets off at ≥ t" field; click a
  hex to place (dashed yellow badge + outline), click again to take back, ✕ in the list, Esc takes the last one back;
  **Lay N** / Enter / Done, **Lay none**. Plan steps `mine-pick` / `mines-placed`, sentences, Done meaning ("Done · lay
  2"), registry lines `mine-type`, `mine-place`, `mine-confirm`, help opens at Deployment in this phase.
- **Clear:** `moveEnvelope.clearable: MineClearing[]` — as `MovementDisplay` enables Clear (infantry in a hex with a
  minefield it knows of), with that dialog's numbers per unit (10+/5-, mine engineers 9+/3-, BA mine-clearance
  manipulators 6+/2-). `move {clearMinefield: type}` sends a fresh path with only the `CLEAR_MINEFIELD` step on that
  minefield, as the Clear button does; the engine resolves it after the firing phase. Client: a **Clear … minefield**
  button → plan step `clear-mine` with the odds → Enter / Done ("Done · clear"); registry line `clear-mine`.
- **Seeded scenarios:** MMS v2 has no minefields (`ScenarioV2`: "TODO minefields"; only v1 has per-faction
  allotments). `ScenarioMinefields` reads an optional top-level `minefields:` block the engine's loader ignores —
  per faction `toLay: {type: n}` and `laid: [{type, at, density, setting}]` — and seeds the game before the server
  has it, as the server's own minefield deployment would (owner's team knows of them, vibrabombs listed). The S7
  scenario contract (`s7.scenario-input/1`) has no minefields; arena bouts can use this block once the manager writes it.
- Found live (by hand on the dev gateway): the actor picker said "None of your units can act right now" in the mine
  phase, the turn-order line said "Your last unit to lay minefields", and the header showed round "-1" before the
  first initiative — all fixed (no picker / no unit count in this phase; round shown as "–" until round 1).
- Live tests (`MinefieldLiveTest`, `GatewayTestMinefield.mms`): each side sees only its own seeded minefield, the
  spectator both; the allotment; six refused orders (over the allotment, a bad setting, a taken hex, a type not
  allotted, a density not offered, off the map) send nothing; a valid order places both minefields on the server
  (with the vibrabomb in its list) and spends the allotment, Red sees them, Blue doesn't. With every d6 a six (a
  test RNG): the platoon is offered its minefield at 10+/5- (the Rifleman nothing; a 'Mek's clear is `bad-request`),
  the clear step reaches the server, the Rifleman steps into Blue's minefield — a `mine` event for it, and the
  minefield is revealed to Red — and after the firing phase a `mine-cleared` event and the minefield is gone.
  Gotcha: an RNG that returns `max-1` for every range stalled the server (some "pick until different" loop); only
  d6 rolls are fixed now.
- **A6 test flake found and fixed (pre-existing):** `PlayActionsLiveTest.goingProneAndStandingUp…` failed in about a
  third of full runs ("the server never saw: unit … has moved"). With a diagnostic on timeout, the server showed the
  stand-up played (2 MP charged) but the piloting roll failed: the unit stayed prone and the engine gave it the turn
  again (`SpecificEntityTurn`) to try once more, so it was never "done". The test now accepts the charged MP, done, or
  the phase having moved on. Not an M2 change; the gateway's handling was right.
