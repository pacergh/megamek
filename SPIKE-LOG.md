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

## Milestone 3 — View-model serializer

- `ViewModel` (Java records = the wire contract) + `ViewModelBuilder.build(Game, seq)` / `buildJson(...)`.
  Read-only over the authoritative `Game`; nothing is re-implemented — MP, armor, heat etc. are whatever the engine
  reports (e.g. the test Atlas at 7 heat reports walk 2 / run 3, not its 3/5 base — the engine applies heat effects).
- Fallback harness `SampleGames.twoUnitGame()` (gateway/unittests): 16×17 board with hill/woods/water, Alice's Archer
  ARC-2R vs Bob's Atlas AS7-D (unit files from `megamek/testresources/data/mekfiles`, already in the repo), round 3,
  movement phase, damage + heat + pilot hits, per-round initiative reports.
- Tests: `./gradlew :megamek:gatewayTest` → 9/9 pass (`ViewModelBuilderTest` 7, `GatewayServerTest` 2 — the latter uses
  a real `java.net.http.WebSocket` client against the embedded server on a random port).
- Deviations from the target schema (deliberate):
  - Coordinates are MegaMek-native **0-based** (`x=3,y=11` is the Java client's hex "0412").
  - `turn` is called **`round`** (MegaMek's term; "turn" means one player's move within a phase). `activePlayerId`
    added alongside `activePlayer`.
  - Terrain entries are always `"name:level"` using `Terrains.getName` internal names (`woods:1`, `water:1`,
    `building:2`, `pavement:1`), never bare names, so clients parse one format.
  - Added: `schemaVersion`, `seq` (monotonic snapshot counter), `players[]`, `board.id/name/boardCount`,
    unit `chassis/model/unitType/ownerId/boardId/secondaryFacing/armorMax/internalMax/doomed/deployed/done/removed`,
    pilot `unconscious/dead`. Units that left the game (graveyard) are listed with `removed:true, pos:null`.
- Findings:
  - `GameReports` stores rounds positionally (`add()` appends a new list whenever the round is "new"), so reports must
    be added in round order; round 0 is filed under round 1. The builder reads rounds `max(1,r-1)..r`.
  - `Report.text()` returns HTML (spans, `<br>`, sprite `<img>` codes); flattened to plain text lines. It is stateful
    (`tagCounter`) → must be called under the game lock. `Report` imports Swing/`GUIPreferences` (client coupling).
  - `Player.getColour()` returns `megamek.client.ui.util.PlayerColour` — engine model depends on a client-UI package.
  - **The view is omniscient** (no double-blind / hidden-unit / obscured-report filtering) — SPIKE-TODO before
    exposing to players of a hidden-information game.
