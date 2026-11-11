# MegaMek web gateway (spike)

A read-only spectator feed for a MegaMek dedicated server: the gateway runs in the same JVM as the server, listens to
the authoritative `Game`, and pushes JSON snapshots over WebSocket. The engine stays the rules authority; the gateway
only reads.

```
 Java clients ──TCP 2346──▶ ┌──────────────────────────────────────────┐
                            │ MegaMek dedicated server (unchanged)      │
                            │   Game ──GameListener──▶ GameBridge       │
 Browsers ──HTTP/WS 8080──▶ │   GatewayServer (Javalin) ◀── snapshots   │
                            └──────────────────────────────────────────┘
```

## Layout

| Path | What |
|---|---|
| `src/megamek/gateway/GatewayMain.java` | Entry point: gateway options + the stock `DedicatedServer.start(...)` path |
| `src/megamek/gateway/GatewayServer.java` | Javalin: `/ws`, `/state`, `/health`, static spectator page |
| `src/megamek/gateway/GameBridge.java` | Game listener → snapshots (immediate on phase/turn, debounced otherwise) |
| `src/megamek/gateway/ViewModel*.java` | The JSON view model and its builder |
| `src/megamek/gateway/AttackExtractor.java` | Structured attacks read from the engine's round reports |
| `src/megamek/gateway/Seat*.java`, `Feed.java`, `GameSource.java` | Browser seats: an engine client per seat, its own filtered feed |
| `src/megamek/gateway/Commands.java`, `CommandHandler.java` | The typed command contract and its translation into engine calls |
| `src/megamek/gateway/ScenarioSeeder.java` | Loads an MMS scenario into the running server; optional Princess bots |
| `src/megamek/gateway/S7*.java` | Solaris VII campaign bouts: scenario-input in, signed bout-result out (see below) |
| `client/` | HTML5 spectator client (Vite + TypeScript), served at `/` when built — see below and `client/NOTES.md` |
| `resources/megamek/gateway/web/spectator-test.html` | The spike's minimal canvas page, kept as a fallback at `/spectator-test.html` |
| `scenarios/GatewaySpikeDuel.mms` | Rifleman vs Marauder, 16×17 (bots) |
| `scenarios/GatewayTestDuel.mms`, `GatewayTestCloseDuel.mms` | The same 'Meks pre-placed far apart / 4 hexes apart: human seats |
| `scenarios/s7-sample-bout/` | A campaign manager bout: `scenario.mms` + `scenario-input.json` |
| `unittests/` | View-model, transport and live bot-game tests (`./gradlew :megamek:gatewayTest`) |
| `tools/record-frames.mjs` | Headless spectator: logs every frame (Node 22+) |
| `src/megamek/gateway/JavaSeatMain.java` | A Java client (Princess) in its own JVM taking a seat by name (`runJavaSeat`) |
| `docs/sample-state-frame.json`, `docs/sample-board-frame.json` | Real captured `state` and `board` frames |
| `../gateway.gradle` | Source sets, `runGateway`, `gatewayServerJar`, `gatewayServerDist` |
| `../../docker/gateway/` | Multi-stage Dockerfile (mm-data as a BuildKit named context) |

## Run

From the repository root (needs the staged `megamek/data`, as for any MegaMek run from source):

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```

Then open <http://localhost:8080/> — the spectator client if it was built (next section), otherwise a redirect to
`/spectator-test.html`. `?step=0` for live; the default plays frames back at one per 700 ms.

Gateway options (anything else goes to the dedicated server, e.g. `-port`, `-password`, a savegame file):
`--ws-port N` (8080), `--ws-host H` (0.0.0.0), `--scenario FILE`, `--bots`, `--rounds N`, `--pace MS`, `--loop`,
`--seat-key KEY` (browsers need it to take a seat), `--seat-grace S` (keep an abandoned seat S seconds, default 120),
`--no-seats`, `--no-spectators` (no omniscient feed: use it for double-blind / hidden-unit games),
`--demo` (no engine; a hardcoded frame), `--scenario-input FILE`, `--results-url URL`, `--ws-port-offset N` (see
"Solaris VII campaign bouts" below).

Cross-play (a Java seat and a browser seat in one game): start the server with a scenario and no `--bots`, take one
seat from a browser (`/?seat=Red%20Team`) and the other from a Java client — the Swing client
(`./gradlew :megamek:run --args='-client -server 127.0.0.1 -port 2346 -player_name "Blue Team"'`) or, to have it play
itself, `./gradlew :megamek:runJavaSeat -PjavaSeatArgs="--port 2346 --name Blue_Team"` (Princess in its own JVM;
underscores stand for spaces).

Browser players: run a scenario without `--bots` (e.g. `gateway/scenarios/GatewayTestCloseDuel.mms`) and pick a
seat in the client's "Play as" menu, or open `/?seat=Red%20Team`. Each seat is an engine client connected to the
server, so a seated browser sees exactly what the server shows that player. The Orders panel drives the game: click a
highlighted hex to plan a move (click again or R / Shift+R to turn, Enter to move), click an enemy to see to-hit
numbers and fire, Done in report phases. Esc drops a plan. The header's replay slider (or ← / →, L for live) scrubs
back through the current game. A reload or a dropped connection resumes the seat. **Concede** (next to Leave) gives
the game to the other side: the engine's own forced victory, as the gamemaster's `/end` does, and the seat then plays
out its remaining turns without orders, so the game ends even if the player has closed the tab. A launcher can open
the client as `/?return=<its page>&returnName=<its name>` to get a "← Back to …" link in the header and on the
victory banner (http(s) URLs only); the Solaris VII campaign manager does.

## Solaris VII campaign bouts

The Solaris VII campaign manager (a separate program; the two only exchange JSON over HTTP) launches one gateway per
bout through its local orchestrator. It writes the generated `scenario.mms` and, beside it, its
`s7.scenario-input/2` document `scenario-input.json` (the gateway also loads `/1`), then runs its `MEGAMEK_SERVER_COMMAND`, e.g.

```bash
/path/to/gateway-server/megamek-server.sh --scenario {scenario} -port {port} --ws-port-offset 6000 --bots --rounds 30
```

- **Pilot line in** (`S7ScenarioInput`, `S7PilotLine`): the document beside `--scenario` (or `--scenario-input FILE`;
  alone, it loads the document's own MMS) is read strictly, and each side's `edge`, `toughness`,
  `initiativeModifier` and `woundPenalty` go onto the crew of the entity whose id is `unit.externalId` (101 / 201),
  with the game options that make the engine use them (`edge`, `toughness`, `individual_initiative`). A wound penalty
  is +N to gunnery and piloting; at 3 or more (the manager's Critical tier) the pilot starts unconscious. A bad
  document fails the launch (exit 2).
- **Play**: humans take the two seats by faction name in the web client, or `--bots` gives both factions to Princess
  (no retreat in the arena). Without `--bots`, Princess still takes any faction the scenario itself declares as a
  bot (an MMS `bot:` block, played with that behavior), and the others stay open seats: the manager's training
  simulator uses this for "human vs Princess" (and declares both sides for a bout that plays itself). `--rounds N` is the engine's game turn limit: still undecided after N rounds = a draw.
  An ejected pilot leaves the field (the engine's "ejected pilots flee"), so ejecting concedes the bout.
- **Result out** (`S7Bout`, `S7BoutResult`, `S7ResultReporter`): when the engine enters the victory phase, the
  gateway builds `s7.bout-result/1` (winner and reason, each unit's armor/internal remaining and max, its state, pilot
  hits / dead / ejected, the log tail), writes it to `bout-result.json` beside the document, and POSTs it to
  `MEGAMEK_RESULTS_URL` (or `--results-url`) with `X-S7-Signature: sha256=<hex HMAC-SHA256(body,
  MEGAMEK_GATEWAY_SECRET)>`. Both come from the server process's environment, which the orchestrator passes on.
  Network errors and 5xx are retried with back-off; a 4xx refusal is final (the file stays for a manual paste).
  The POST is plain HTTP/1.1 (Node, under the manager's Next.js, drops the JDK client's default `h2c` upgrade offer).
- `--ws-port-offset N` puts the gateway on the server's port + N, so each bout's web client has its own port.

### Entrances and Ishiyama (`S7Boards`, `S7Ishiyama`; confirmed by John 2026-11-10)

Every campaign bout, of any version, enters **west and east**: side A (and a free-for-all's a, c, e, …) from the west,
side B (b, d, f, …) from the east. On the campaign's own boards that is their painted entrances (zone 1 west, zone 2
east; Defiance Arena's pens and gates as the bout names them); on a stock board (a district's main, a Reaches venue)
the west and east map edges, whatever edge the scenario named. **Ishiyama** is the exception, as the canon has it
(secret, variable, 'Mechs transported to random locations; Player's Book p.54): each bout draws its own 2×2 of the
Ishiyama cavern tiles (each corner open towards its neighbours; seeded by the bout id, so fixed for the fight and
different between fights), and every combatant starts at a random open cavern hex of its own.

### Human seats and watch links (`s7.seat-request/1` → `s7.seat-grants/1`)

A campaign bout may have **human seats**: every participating person flies their own combatant (player vs player,
player vs GM, N players vs the GM, any mix of humans and Princess on a team side, a multi-human free-for-all), and
everyone else watches.

- **In:** the manager writes `seat-request.json` beside `scenario-input.json` (or `--seat-request FILE`):
  `{ contract: "s7.seat-request/1", boutId, joinDeadlineSeconds, seats: [{ faction, unitId }] }` - the factions a
  human will fly (each with its unit id, checked against the scenario-input). It is read strictly; a bad one fails
  the launch (exit 2). The scenario-input's unit and pilot payloads are untouched: seats ride beside them.
- **Princess** flies every combatant not in the request from the start, whatever `--bots` or the MMS says.
- **Out:** once the game is loaded the gateway writes `seat-grants.json` beside the document (owner-readable only):
  `{ contract: "s7.seat-grants/1", boutId, issuedAt, joinDeadline, seats: [{ faction, side, unitId, playerId,
  token }], spectatorToken }`. Tokens are per bout, 24 random bytes, prefixed with what they open (`a-101-…` is side
  A's unit 101; `watch-…` the spectator token). This is the launch's answer: the manager's orchestrator waits for it.
- **Join link** `/?seat=<faction>&token=<join token>`: the client joins with the token. That seat only - a seat
  without a grant is `princess-seat`, a missing token `seat-token-needed`, someone else's `bad-seat-token` - and the
  seat's engine client orders only its own units (`not-your-unit` for an ally's or an enemy's). The same link
  reopens a held seat from another tab or device. The "Play as" picker is hidden (`hello.seatTokens`).
- **Watch link** `/?watch=<spectator token>`: the socket opens as `/ws?watch=…` and follows the omniscient spectator
  feed, read-only (`read-only` for every command). Without the token a connection gets no spectator feed
  (`hello.spectators` false, `hello.watchToken` true) and `/state` answers `no-state`.
- **Join deadline:** a seat nobody has claimed when `joinDeadline` passes is flown by Princess, and after the
  deadline so is a seat whose player leaves (or whose browser stays away past `--seat-grace`). A bout never waits
  on a human forever.

The Java client still connects to the MegaMek port by player name (MegaMek has no per-player password): keep that
port unreachable from players' machines and hand out only the web links.

`scenarios/s7-sample-bout/` is a real manager-generated bout (also the tests' contract fixture):

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout/scenario.mms --bots --rounds 30 -port 2346"
```

## Spectator client (`client/`)

A read-only HTML5 spectator: canvas hex board in MegaMek's exact geometry, unit tokens (owner colour, facing,
MegaMek unit icon or type glyph, armor/heat), click-for-detail panel, players, whole-game log, connection state and a playback queue.
Needs Node 20+ (tested with Node 26 / npm 11).

Build it (type check + wire-contract tests + Vite build into `client/dist/`):

```bash
cd megamek/gateway/client && npm ci && npm run build
```

or from the repository root, through Gradle:

```bash
./gradlew :megamek:buildSpectatorClient
```

`processGatewayResources` copies `client/dist/` (minus source maps) to the classpath as `megamek/gateway/client/`,
so `runGateway`, `gatewayServerJar` and `gatewayServerDist` all serve it at `/` once it has been built; add
`-PgatewayBuildClient` to any of them to build the client first. Without a build, `/` falls back to the test page.

Develop against a running gateway with hot reload (the dev page connects straight to `ws://localhost:8080/ws`):

```bash
cd megamek/gateway/client && npm run dev
```

Then open <http://localhost:5173/>. Query parameters: `?step=ms` (playback pace, default 700, `0` = live),
`?catchup=0` (strict pacing, no speed-up on long backlogs), `?ws=ws://host:port/ws` (another gateway), `?demo`
(render `docs/sample-state-frame.json` with no gateway), `?tour=0` (no first-visit tour). Every control and key is in
the [Player guide](#player-guide) below and in the client's own **? Help** panel.

`client/test/contract.test.ts` parses `ViewModel.java`, `Frames.java` and the Java wire-contract test and fails
`npm run build` if the TypeScript types (`client/src/protocol.ts`) drift from them.

## Player guide

The web client explains itself while you play: a first visit shows a short tour, the **strip under the header always
says what to do next**, and **? Help** (or `?` / `H`) lists every control by phase, opening at the phase you're in.
This section is the same help on paper. The in-app panel is rendered from `client/src/guide/controls.ts`, which also
binds the keys, and `client/test/playerGuide.test.ts` fails if a key bound there is missing here.

**Joining.** Open the game page. To play, choose your side in **Play as** (or open the link you were given, e.g.
`/?seat=Red%20Team`); until then you're watching. You see only what your side sees.

### Any time
- **The strip** reads "Your turn" (yellow, with a yellow frame round the board), "Press Done", "Waiting for … to
  move…", "Watching", "Replay" or "Game over", followed by the next step.
- **Done** (`Enter`) carries out what you planned: deploy, move, fire, attack, pass, or "I've read this report". Its
  label says what it will do ("Done · move", "Done · fire 3"); when it's greyed, hover it to see why.
- **Undo** (`Esc`) drops the plan you haven't sent yet. Orders already sent can't be taken back. With nothing planned,
  `Esc` deselects the unit; with help open, it closes help.
- Choose the unit to give orders to by clicking it (your units waiting for orders have a dashed ring) or its button in
  **Orders**; with only one, it is picked for you.
- In a phase the web client has no orders for yet, **Done** / `Enter` (or **Pass**) ends the unit's turn.

### Deployment
Put your units on the map in your deployment zone. In most bouts there is no separate phase: units walk on during the
first movement turn, with the same controls. When the bout gives you minefields, you lay them first, in a phase of
their own.
- Click a highlighted (blue, outlined) hex to place the unit there, facing the middle of the map.
- `R` turns it clockwise, `Shift+R` anticlockwise (or **↻** / **↺**).
- `Enter` or **Done** (**Deploy**, or **Enter only** when walking on) puts it there; walking on, you can instead click
  a coloured hex to move on in. `Esc` / **Undo** picks another hex.
- **Minefields** (when the bout gives you some, before the first initiative): choose a type in **Orders** (each button
  says how many are left) and a **Density** (the damage it does, 5–30; a vibrabomb also gets the weight in tons that
  sets it off), then click hexes to place them — click one again to take it back. `Enter`, **Done** or **Lay** lays
  them all (any you don't place are lost); **Lay none** skips; `Esc` takes the last one back. Opponents don't see your
  minefields until one is found or set off.

### Movement
Players take turns moving one unit at a time; the side that lost initiative moves first. How far and how you move
changes to-hit numbers for and against you, and the heat you build.
- Select your unit: its reachable hexes light up — green walk, yellow run, blue jump — with the MP each costs.
  **Walk/Run**, **Backwards** and **Jump** change how it moves.
- Hover a coloured hex to see the engine's path; click it to plan; click it again, or `R` / `Shift+R`, to turn.
- Or go **step by step**: `W` (**↑ Step**) one hex forward, `S` (**↓ Back**) one back, `R` / `Shift+R` one turn,
  `Backspace` (**⌫**) takes the last step back. Orders shows the MP used and left after every step and any piloting
  roll the path needs; a clicked hex goes on from where the steps end, and you can stop wherever you like.
- `Enter`, **Done** or **Move** sends the move; **Stand still** ends the unit's movement without moving; `Esc` /
  **Undo** / **Clear** drops the plan.
- **Go prone**, **Stand up** (or **Careful stand**), **Hull down** are steps of the move, offered when the rules allow
  them where the path ends; Orders shows the MP and any piloting roll (standing up needs one; a failure is a fall).
- With a jammed autocannon, **Unjam** spends the turn clearing it (the attempt is rolled after firing).
- Infantry standing in a minefield can **Clear** it instead of moving: Orders shows the roll that clears it and the
  roll that sets it off, and `Enter` spends the turn on it. A unit that moves into a minefield may set it off; the
  engine rolls, and a hit pops up as an alert.
- **Charge** (or **DFA** — death from above — for a unit with jump jets), then click an enemy that has already moved:
  the engine plans the path, shows the odds and the damage dealt and taken; `Enter` moves and declares the attack.

### Firing
Each unit declares its weapon attacks. All fire is resolved together at the end of the phase, so the order doesn't
matter. A unit can split its fire between targets: the first in its forward arc is the primary, the others are harder
to hit.
- Click an enemy unit to see your to-hit number for every weapon (hover a row for the modifiers). Usable weapons
  start ticked; untick what shouldn't fire.
- **↶ Twist** / **Twist ↷** turns the torso a hexside for the attack (or **Flip arms** to fire the arm weapons
  backwards): the engine's numbers are recomputed and the forward arc is tinted on the board.
- A weapon with modes (a rotary AC's rate of fire, …) or more than one ammo bin (slug / cluster) has menus in its
  row; the engine's numbers and heat follow the change.
- **Aimed shots:** when the target can't move (or your targeting computer is set to aim) the target's paper doll
  appears; click a location to aim there (weapons that can aim get a ✓). **Called shots** (TacOps option): **High**,
  **Low**, **Left**, **Right** — +3 to-hit. Aiming and calling don't mix, as in the engine.
- **Split fire:** `T` (**+ Target**) holds the ticked weapons for this target; click another enemy and tick what fires
  at it. The engine's numbers count the held attacks: Orders marks the **primary target** (the first one in the
  forward arc) and the **secondary target +N** on the others (+1 under the core rules; Total Warfare makes it +2
  outside the forward arc), and held targets get a dashed ring. Click a held target to change it, ✕ to drop it; `Esc`
  takes the last one back.
- `Enter`, **Done** or **Fire** declares the attack (everything held too); **No attack** holds fire; `Esc` / **Undo**
  picks another target.
- `F` (or **Fire** on the board) shows or hides fire lines and hit flashes.

### Physical attacks
Units next to an enemy can punch, kick or push it. Resolved together at the end of the phase.
- Click an adjacent enemy for punch, kick and push with to-hit and damage; the likeliest hit is pre-selected. A unit
  with a club or hatchet gets a **club** option too.
- `Enter`, **Done** or **Attack** makes it; **No attack** skips; `Esc` / **Undo** picks another target.

### Reports & end of round
Initiative, each phase's results and the end of the round (heat, damage) are reported in the game log. Read them,
then press **Done** (`Enter`); the game moves on when every player has.

### The board
- Drag (two fingers on a trackpad) to pan; wheel, pinch, `+` (or `=`) and `-` to zoom; `0` or double-click to fit.
- Click any unit (or a row in **Units**) for its armour, heat, pilot and this round's attacks; hover a hex for its
  number, level, terrain, any minefield you know of, and who is there.
- **Minefields** you know of are small badges in the hex, in the owner's colour: the type's letter (C conventional,
  D command-detonated, V vibrabomb, A active, I inferno, …) and the density.

### Watching & replay
- The replay slider in the header looks back through this game while the live game carries on; `←` / `→` step through
  it; `L` or **Live ⏭** returns to the live game.
- `Space` (**❚❚**) pauses or resumes incoming frames; the pace menu sets how fast queued frames are shown.

### Your seat & leaving
- **Play as** takes an open seat. **Leave** (top right) gives your seat back and you watch instead.
- **Leave game** goes back to the page that opened the game (your seat is kept a couple of minutes), or, without one,
  gives your seat back.
- **Concede** gives up the game: your opponent wins and the result is reported. It can't be undone.
- **Resync** asks the server to send the game state again.

**Touch.** The page works at phone width — the panels stack under the board and help goes full screen — but it isn't
touch-optimised yet: taps work as clicks, and there are no gestures for turning (use **↺** / **↻**). A mouse and
keyboard play best.

## Protocol (`mm-spectator/0.10`)

Server → client frames: `hello` (on connect), `board` (every map with its hexes; on connect and whenever a map
changes), `state` (full snapshot without hexes; names its `boardRevision`), `joined` / `left` (seat changes),
`conceded` (0.7), `error`, `pong`. On connect, `resync` and seat changes the latest `board` frame is sent before the latest `state`.
Client → server: `ping`, `resync`, `join {playerId | player, key?}`, `resume {token}`, `leave`, `concede` (0.7:
seated only; refused with `game-over`, or `no-opponent` unless exactly one opposing side has units). Spectators get
`error` / `read-only` for anything else.

Seated players also send commands (`Commands.java`, each may carry a `requestId` that the reply echoes):
queries `moveOptions` → `moveEnvelope`, `planMove` → `movePlan`, `planAttack` → `attackPlan`, `planPhysical` →
`physicalPlan`, `deployOptions` → `deployEnvelope` (computed by the engine's own client-side code), and commands
`done`, `move` (incl. walk-on `deployAt`), `fire`, `physical`, `pass`, `deploy` → `ack {sent}`.
Commands become the same packets a Java client sends; the server validates them (an illegal move is refused or
clipped by the server, never by the gateway).
0.8 added the battlefield readout (`units[].locations`, `heatCapacity`, `heatBuildup`, `crits`, `hullDown`;
`state.turns`, `turnIndex`, `initiative`, `events`) and player actions (`steps`, charge/DFA `attack`, twist/flip,
aimed and called shots, `setMode`, `setAmmo`, club); see `WEBCLIENT-PLAY-REPORT.md` in the fork root.
0.9: `planAttack` / `fire` take `declared` — weapons held at other targets this turn, which the gateway adds to the
seat's game (`game.addAction`, as the Java firing display does) so the engine's to-hit carries the secondary-target
modifier; `attackPlan.targets` gives each target's role (primary, or the secondary modifier). `fire` sends the
attacks at forward-arc targets first, as the Java client's Done does. Also 0.9, minefields: `state.minefields`
(`pos`, `type`, `density`, `ownerId`, `setting`; a seat gets the ones the engine told its player about, the spectator
feed all; absent when there are none); `mineOptions` → `mineAllotment` and `layMines` for the minefield deployment
phase (the gateway applies the Java minefield display's limits first, since the server adds whatever it is sent);
`moveEnvelope.clearable` and `move.clearMinefield` for infantry clearing a minefield; minefield events (`mine`,
`mine-cleared`, `mine-accident`, `mine-found`). A scenario may carry a gateway-read `minefields:` block (MMS v2 has
none yet) — see `ScenarioMinefields.java`.
Additive within 0.10 (the Solaris VII play-UI readout — new keys only, no existing field changed): `state.hits`, each
hit of the round's attacks as the engine reported it (`attackIndex` → `attacks[].index`, `targetId`, `location`,
`damage`, `internal`, and the engine's own `armorLeft` / `internalLeft` / `armorDestroyed` / `sectionDestroyed`
lines; absent when the round has none), and `state.heatRisks`, the units at or over the engine's first shutdown heat
(`HeatShutdownTargets.FIRST_SHUTDOWN_HEAT`, 14) with its Avoid number, the ammunition-risk heat HeatResolver rolls at
(19) and the automatic-shutdown heat (30, or 50 on the TacOps scale); absent when no unit is at risk.
See `ViewModel.java` for the shapes and `docs/sample-board-frame.json` / `docs/sample-state-frame.json` for real
captured frames.

- Terrain: `"name:level"`, plus `"@exits"` when the terrain has exits (bit d = connects towards direction d).
- `state.attacks`: the current round's resolved attacks (attacker, target, weapon, to-hit, roll, hit, damage,
  locations), read from the engine's reports by `AttackExtractor`.
- `state.victory`: winners, only in the victory phase.
- `units[].icon` (0.6): the unit's MegaMek icon on this gateway (`/art/units/...`) or null; `hello.unitArt` says icons
  are on, and the client must then show the art's attribution (CC BY-NC-SA 4.0, see `client/README.md`). Icons come
  from the operator's mm-data at runtime (`--unit-art DIR` / `MEGAMEK_UNIT_ART_DIR` / `data/images/units`), never
  from the jar; `/art/credits` is the attribution page.

The spectator feed is omniscient (no double-blind filtering) — fine for open arena spectating; a seated player's feed
is built from that player's engine client, which the server filters (double-blind, hidden units, obscured reports).
