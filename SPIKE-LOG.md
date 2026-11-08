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

## Milestone 4 — Live wiring on the real dedicated server

- `GatewayMain` = gateway options + the **unchanged** `DedicatedServer.start(rest)` path, then
  `Server.getServerInstance()`; `GameBridge` attaches a `GameListenerAdapter` to the server's authoritative `Game`.
- **Only engine change:** `Server.runUnderServerLock(Runnable)` — a 3-line public hook that runs an action inside the
  same `synchronized (serverLock)` the packet pump uses. Snapshots are built under it, so the gateway never reads a
  half-applied packet. Building/sending never happens on the packet thread (the listener only flags work).
- Debounce 100 ms (one packet fires a burst of entity events → one frame); identical consecutive states are not
  re-sent; a 2 s watch tick re-attaches when the server swaps its `Game` (savegame load, post-victory reset) and
  picks up report-only changes (reports fire no server-side event).
- `ScenarioSeeder` (mirrors `megamek.utilities.ScenarioGameRunner`): `ScenarioLoader(file).load().createGame()` →
  `server.setGame` → `applyDamage` → `calculatePlayerInitialCounts`, under the server lock. With `--bots`: faction 1
  = `HeadlessClient` watcher, other factions = Princess via `BotFactory`. Without `--bots` the factions are open seats a
  Java client can claim by player name (cross-play path; not exercised tonight).
- Sample scenario `megamek/gateway/scenarios/GatewaySpikeDuel.mms`: Rifleman RFL-3N vs Marauder MAD-3R,
  `AGoAC Maps/16x17 Grassland 2.board`.
- **Verified end-to-end:** `--scenario … --bots --pace 400` with `record-frames.mjs`: 49 frames for one full game,
  21 with unit changes (positions, facing, armor 110→19 / 184→62, heat), phases lounge→initiative_report→movement→
  firing→end_report, both 'Meks destroyed in round 17 with the ejected pilots appearing as new units (ids 202/203),
  then reset to lounge. Browser pane showed the board + units moving. A real captured frame is saved as
  `megamek/gateway/docs/sample-state-frame.json`.
- Findings:
  - Bot-vs-bot games run at Princess speed (a whole duel in ~5–60 s). Server-side `--pace` (watcher withholds its
    report-phase "done") is **best effort only**: `TWGameManager.resetActivePlayersDone()` pre-marks unit-less
    players done and report phases don't reset it, so the watcher often isn't waited on. Real fix chosen: client-side
    playback queue in the spectator page (`?step=700` default, `?step=0` = live). This is also the natural place for a
    future anti-ghosting spectator delay.
  - A lone ejected pilot keeps its side "alive" and Princess ignores it, so a game can stall without victory;
    `--loop` therefore implies `--rounds 20` (watcher sends `/victory`, as ScenarioGameRunner does).
  - After victory the server resets to the lobby and the bots disconnect; `--loop` waits for `LOUNGE`, drops the
    watcher, pauses 8 s, reloads the scenario.
  - Pre-existing noise in logs: `RandomUnitGenerator` ERRORs (RAT data) and an AutosaveService error line at start;
    unrelated to the gateway.
  - Cosmetic terrain (`ground_fluff:N`) is included in hex terrain; clients can ignore it (possible filter later).

## Milestone 5 — Slim server-only build + Dockerfile

- Gradle (in `megamek/gateway.gradle`):
  - `:megamek:gatewayServerJar` → `megamek/build/gateway-jar/MegaMekServer.jar` (engine + gateway classes/resources,
    `Main-Class: megamek.gateway.GatewayMain`, manifest `Class-Path: lib/…`).
  - `:megamek:gatewayServerDist` → `megamek/build/gateway-server/` = jar + `lib/` + `mmconf/` (no skins/user files) +
    `scenarios/` + trimmed `data/` from mm-data (8 unit files, 3 board packs, names). `-PgatewayMmData=…` overrides
    the mm-data location (used by Docker).
  - Size: dist **~53 MB** (14 MB jar, ~37 MB libs, 2.6 MB data) vs. the full MegaMek data tree alone at 865 MB.
- **Coupling finding (jdeps, static):** 3,650 of 3,808 MegaMek top-level classes (96 %) are reachable from
  `GatewayMain` — and the same from `DedicatedServer`, `Game`, `Entity` or `Report` alone — including 695 of 740
  `megamek.client.ui` classes and `ClientGUI`. Shortest paths: `Server → client.ui.util.PlayerColour`;
  `ScenarioSeeder → HeadlessClient → ClientGUI`. So client UI classes cannot be excluded from the jar safely; I did
  not try to untangle this tonight (per instructions) and ship all engine classes.
- **Runtime reality (-Xlog:class+load over a full bot game):** only 25 `client.ui` classes actually load
  (`Messages`, `GUIPreferences`, `PlayerColour`, `BoardView`, several sprites, `PilotToolTip`, …). 42 of 77 lib jars
  (~15 MB) never load. Excluded conservatively (UI/graphics/PDF/mail only): flatlaf*, jsvg, batik-*,
  xmlgraphics-commons, xml-apis-ext, pdfbox*, fontbox, gifencoder, commonmark, jakarta.mail. Kept despite not
  loading: commons-io/-text/-collections4, freemarker, mxparser (xstream savegames), **sentry** (MMLogger.error(Throwable)
  calls `Sentry.captureException`; dropping it would crash the first logged exception). Slim build does not support
  the dedicated server's `-mail` option.
- **Verified from the dist directory** (`java -Djava.awt.headless=true -jar MegaMekServer.jar --scenario … --bots
  --rounds 8`): full game, 21 frames, no class-loading errors, and the RandomUnitGenerator ERROR noise disappears
  with the trimmed data.
- **JRE (not JDK):** `jdeps --print-module-deps` → java.base, java.desktop, java.instrument, java.management,
  java.naming, java.prefs, java.scripting, java.security.jgss, java.sql, jdk.unsupported (+ jdk.javadoc, a static-only
  reference). A **51 MB `jlink` runtime with 12 modules and without jdk.javadoc** ran a full game (23 frames, zero
  exceptions, ~410 MB RSS). `java.desktop` is required even headless (engine uses AWT `Color`/Swing types).
- **Dockerfile:** `docker/gateway/Dockerfile` (+ `Dockerfile.dockerignore`), multi-stage `eclipse-temurin:21-jdk` →
  `eclipse-temurin:21-jre`, non-root user, `EXPOSE 2346 8080`, default CMD = looping bot duel. Composite build handled
  with a BuildKit **named context**: `docker build -f docker/gateway/Dockerfile --build-context mmdata=../mm-data -t
  megamek-gateway .`; only mm-data's build files + the data slice are copied.
- **BLOCKER: Docker could not be built or run tonight — no container runtime on this machine** (no docker, podman,
  colima, OrbStack). Mitigation: I reproduced the Dockerfile's build stage exactly (same ignore rules, same mm-data
  slice, same Gradle command) in a scratch `/src/{megamek,mm-data}` layout: it builds the identical 49 MB dist. The
  runtime stage is plain `COPY` + `java -jar`, validated by the jlink run above. Untested parts: the `COPY --from=mmdata`
  globs/JSON-form paths with spaces, `useradd` in the JRE image, and the BuildKit cache mount.

## Milestone 6 — Polish: automated end-to-end test, and two bridge fixes it found

- `LiveBotGameEndToEndTest`: real `Server` (random port) + `GameBridge` + `GatewayServer` + `ScenarioSeeder` with
  Princess bots + a `java.net.http.WebSocket` spectator. Asserts movement and firing phases are both seen, `seq`
  strictly increases, the 16×17 board has 272 hexes, both 'Meks + pilots are present, the log is non-empty, and unit
  state changes over the game. ~3 s. 5/5 consecutive green runs after the fixes below; whole suite 10/10.
- Fix 1 — **phases were being skipped:** Princess can finish a whole phase in < 100 ms, so the debounce coalesced
  entire movement phases (the spectator went `lounge → firing`). Phase and turn changes are now snapshotted
  immediately on the thread firing them (the thread mutating the game) and published in FIFO order on the gateway
  executor; only entity-update bursts remain debounced.
- Fix 2 — **attach gap:** after `server.setGame(...)` the bridge re-attached only on its 2 s watch tick, missing the
  first round. `GameBridge.syncNow()` is now called right after a scenario load. SPIKE-TODO: a savegame loaded by a
  Java client still has up to 2 s of gap (fix: a game-replaced hook in `TWGameManager.setGame`).

## Wrap-up

- Engine regression for the one engine edit (`Server.runUnderServerLock`): `megamek.server.*` +
  `ScenarioGameRunnerTest` → 126 classes, 1,053 tests, 0 failures. Full ~18k-test suite not run.
- Final check from a freshly rebuilt dist: both ports up (2346 TCP, 8080 HTTP/WS), `permessage-deflate` negotiated by
  Jetty by default; sample frame 22,974 B raw → 2,580 B deflated (board hexes are 17,131 B of the raw frame).
- Docs: `megamek/gateway/README.md`; report: `MORNING-REPORT.md` (also copied to the Work Area `outputs/`).
