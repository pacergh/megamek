# Web Gateway Spike — Running Log

Branch: `spike/web-gateway` (local only, never pushed). Base: `main` @ `995e0ad5a8` (0.51.01.5).

## Milestone 1 — Preflight (2026-11-07)

- JDK: Temurin 21.0.13 (`java -version`).
- Composite build: `settings.gradle` does `includeBuild('../mm-data')`; `../mm-data` is present (no clone needed).
- Baseline: `./gradlew :megamek:compileJava :megamek:compileTestJava --offline` → **success**.
  - Did NOT run the full `./gradlew build` (full unit-test suite + checkstyle + data staging takes a very long
    time and is not what the spike needs). Assumption: compile of main + tests is an adequate baseline.
- `megamek/data/` is already staged from mm-data (unit_files.zip, boards, etc.).

### Engine API discovered (verified against source, not assumed)

| Concept | Real class / method |
|---|---|
| Dedicated server start | `megamek.MegaMek` `-dedicated` → `megamek.server.DedicatedServer.start(String[])` builds `new Server(pw, port, new TWGameManager(), ...)` |
| Server | `megamek.server.Server` — `getGame()`, `getGameManager()`, `getServerInstance()` (static), `getPort()`, `loadGame(File)` |
| Server thread-safety | Packet handling runs inside `synchronized (serverLock)` (private field) on the packet-pump thread |
| Authoritative game | `megamek.common.game.Game` (Total Warfare), via `TWGameManager.getGame()`; replaced wholesale by `setGame()` on load |
| Event hook | `megamek.common.event.GameListener` / `GameListenerAdapter`; `Game.addGameListener(...)`, fired by `processGameEvent` |
| Server-side events that fire | phase change, turn change, entity new/change/remove, board change, player change, settings change, new action, game end |
| Reports (log) | `Game.getReports(round)` → `List<Report>`; `Report.text()` returns HTML-ish text. Filled by `TWPhaseEndManager` (`game.addReports(...)`) |
| Board / hex | `megamek.common.board.Board` (`getWidth/getHeight/getHex(x,y)`), `megamek.common.Hex` (`getLevel`, `getTerrainTypes`, `terrainLevel`), `megamek.common.units.Terrains.getName(type)` |
| Unit | `megamek.common.units.Entity` (`getId, getShortName, getChassis, getModel, getOwner, getPosition, getFacing, getElevation, getWeight, getWalkMP/RunMP/JumpMP, getTotalArmor/OArmor, getTotalInternal/OInternal, getHeat, isShutDown, isProne, isDestroyed, isDoomed`) |
| Pilot | `megamek.common.units.Crew` (`getName, getGunnery, getPiloting, getHits`) |
| Headless scenario play | `megamek.common.scenario.ScenarioLoader(file).load().createGame()`, and `megamek.utilities.ScenarioGameRunner` (first faction = HeadlessClient watcher, other factions = Princess bots) |
| JSON | Jackson (`jackson-databind` arrives transitively via `jackson-dataformat-yaml`) — reused, no new JSON lib |

## Milestone 2 — Gateway skeleton

- **Library: Javalin 6.7.0** (Apache-2.0; embeds Jetty 11, EPL-2.0/Apache-2.0) — serves the WebSocket and the static
  page from one port. SLF4J output bridged into MegaMek's Log4j2 via `log4j-slf4j2-impl` (Apache-2.0).
  JSON via Jackson `ObjectMapper` (already on the classpath through `jackson-dataformat-yaml`).
- **Isolation decision:** all gateway code is a separate Gradle source set (`megamek/gateway/{src,resources,unittests}`,
  wired by `megamek/gateway.gradle`, applied with one line at the end of `megamek/build.gradle`). Javalin therefore
  never lands on the desktop client classpath or in `MegaMek.jar`. Checkstyle is disabled for the spike source sets.
- Endpoints: `GET /` → redirect to `/spectator-test.html`; `GET /state` (latest snapshot JSON, curl-friendly);
  `GET /health`; WebSocket `/ws`.
- Protocol frames: `hello` (on connect; protocol `mm-spectator/0.1`, spectatorId, readOnly:true), `state`
  (latest snapshot, sent right after hello and on each change), `error` (`read-only`, `bad-json`, `no-state`),
  `pong` (reply to `{"type":"ping"}`); `{"type":"resync"}` re-sends the latest state. Anything else → `error:read-only`.
- All socket writes go through one single-threaded executor (Jetty's blocking send is not concurrent-safe per session;
  also keeps the game thread from blocking on slow browsers). WS idle timeout raised to 30 min + auto pings every 15 s.
- **Verified:** `./gradlew :megamek:runGateway -PgatewayArgs="--demo"`; browser pane at http://localhost:8080/ showed
  `hello` + fake `state`, canvas rendered 16×17 hexes + 2 units. Scripted WS check returned
  `hello, state, error:read-only, pong, error:bad-json`.
