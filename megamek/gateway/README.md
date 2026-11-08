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
| `src/megamek/gateway/ScenarioSeeder.java` | Loads an MMS scenario into the running server; optional Princess bots |
| `resources/megamek/gateway/web/spectator-test.html` | Minimal canvas spectator page |
| `scenarios/GatewaySpikeDuel.mms` | Rifleman vs Marauder, 16×17 |
| `unittests/` | View-model, transport and live bot-game tests (`./gradlew :megamek:gatewayTest`) |
| `tools/record-frames.mjs` | Headless spectator: logs every frame (Node 22+) |
| `docs/sample-state-frame.json` | A real captured `state` frame |
| `../gateway.gradle` | Source sets, `runGateway`, `gatewayServerJar`, `gatewayServerDist` |
| `../../docker/gateway/` | Multi-stage Dockerfile (mm-data as a BuildKit named context) |

## Run

From the repository root (needs the staged `megamek/data`, as for any MegaMek run from source):

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```

Then open <http://localhost:8080/> (`?step=0` for live, default plays frames back at one per 700 ms).

Gateway options (anything else goes to the dedicated server, e.g. `-port`, `-password`, a savegame file):
`--ws-port N` (8080), `--ws-host H` (0.0.0.0), `--scenario FILE`, `--bots`, `--rounds N`, `--pace MS`, `--loop`,
`--demo` (no engine; a hardcoded frame).

## Protocol (`mm-spectator/0.1`)

Server → client frames: `hello` (on connect), `state` (full snapshot; latest one sent right after `hello`), `error`,
`pong`. Client → server: `{"type":"ping"}`, `{"type":"resync"}`; anything else gets `error` / `read-only`.
See `ViewModel.java` for the `state` shape and `docs/sample-state-frame.json` for a real example.

The view is omniscient (no double-blind filtering) — fine for open arena spectating, not for players.
