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
| `client/` | HTML5 spectator client (Vite + TypeScript), served at `/` when built — see below and `client/NOTES.md` |
| `resources/megamek/gateway/web/spectator-test.html` | The spike's minimal canvas page, kept as a fallback at `/spectator-test.html` |
| `scenarios/GatewaySpikeDuel.mms` | Rifleman vs Marauder, 16×17 (bots) |
| `scenarios/GatewayTestDuel.mms`, `GatewayTestCloseDuel.mms` | The same 'Meks pre-placed far apart / 4 hexes apart: human seats |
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
`--demo` (no engine; a hardcoded frame).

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
back through the current game. A reload or a dropped connection resumes the seat.

## Spectator client (`client/`)

A read-only HTML5 spectator: canvas hex board in MegaMek's exact geometry, unit tokens (owner colour, facing,
type glyph, armor/heat), click-for-detail panel, players, whole-game log, connection state and a playback queue.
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
(render `docs/sample-state-frame.json` with no gateway). Keys: space pause, → next frame, L jump to live, +/−/0 zoom,
Esc deselect.

`client/test/contract.test.ts` parses `ViewModel.java`, `Frames.java` and the Java wire-contract test and fails
`npm run build` if the TypeScript types (`client/src/protocol.ts`) drift from them.

## Protocol (`mm-spectator/0.5`)

Server → client frames: `hello` (on connect), `board` (every map with its hexes; on connect and whenever a map
changes), `state` (full snapshot without hexes; names its `boardRevision`), `joined` / `left` (seat changes),
`error`, `pong`. On connect, `resync` and seat changes the latest `board` frame is sent before the latest `state`.
Client → server: `ping`, `resync`, `join {playerId | player, key?}`, `resume {token}`, `leave`. Spectators get
`error` / `read-only` for anything else.

Seated players also send commands (`Commands.java`, each may carry a `requestId` that the reply echoes):
queries `moveOptions` → `moveEnvelope`, `planMove` → `movePlan`, `planAttack` → `attackPlan`, `planPhysical` →
`physicalPlan`, `deployOptions` → `deployEnvelope` (computed by the engine's own client-side code), and commands
`done`, `move` (incl. walk-on `deployAt`), `fire`, `physical`, `pass`, `deploy` → `ack {sent}`.
Commands become the same packets a Java client sends; the server validates them (an illegal move is refused or
clipped by the server, never by the gateway).
See `ViewModel.java` for the shapes and `docs/sample-board-frame.json` / `docs/sample-state-frame.json` for real
captured frames.

- Terrain: `"name:level"`, plus `"@exits"` when the terrain has exits (bit d = connects towards direction d).
- `state.attacks`: the current round's resolved attacks (attacker, target, weapon, to-hit, roll, hit, damage,
  locations), read from the engine's reports by `AttackExtractor`.
- `state.victory`: winners, only in the victory phase.

The spectator feed is omniscient (no double-blind filtering) — fine for open arena spectating; a seated player's feed
is built from that player's engine client, which the server filters (double-blind, hidden units, obscured reports).
