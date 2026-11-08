# Gateway Spike — Morning Report (2026-11-08)

Branch **`spike/web-gateway`** in the fork (local commits only — nothing pushed, no PR, `main` untouched).
Running details, every assumption and each measurement are in [`SPIKE-LOG.md`](SPIKE-LOG.md); run docs in
[`megamek/gateway/README.md`](megamek/gateway/README.md).

**Bottom line: the risk is retired.** A browser receives live MegaMek game state as JSON over WebSocket, read-only, from
a gateway running in-process with the real dedicated server, on a slim server-only build that runs headless on a JRE.
The engine stays the rules authority; the gateway only reads, and needed **one 3-line hook** in the engine.

---

## (a) What works end-to-end

- **Live spectator loop.** `GatewayMain` starts the stock `DedicatedServer.start(...)` path, attaches a
  `GameListener` to the server's authoritative `Game`, and broadcasts a JSON snapshot on change. Loading the sample
  scenario with Princess bots, a browser (and a headless Node spectator) watched full games: deployment → initiative →
  movement → firing → physical → end-of-round reports, positions/facing/armor/heat changing, 'Meks destroyed, ejected
  pilots appearing as new units, victory, reset, and (with `--loop`) the next game.
- **Spectator page** (`/spectator-test.html`): logs every frame, canvas-renders the hex board (elevation/terrain
  tinting), units with owner colour + facing tick, unit table, game log. Playback queue (`?step=ms`) so bot games are
  watchable.
- **Protocol:** `hello` / `state` / `error` / `pong`; `ping` and `resync` requests; anything else → `error:read-only`.
  Also `GET /state` (latest snapshot, curl-friendly) and `GET /health`. Java clients keep using port 2346 in parallel.
- **Tests — `./gradlew :megamek:gatewayTest` → 10/10 green:**
  - `ViewModelBuilderTest` (7) on the hand-built fallback harness (2 players, Archer vs Atlas, damage, heat, pilot
    hits, reports) including a wire-contract test of every JSON field name.
  - `GatewayServerTest` (2): a real `java.net.http.WebSocket` client against the embedded server.
  - `LiveBotGameEndToEndTest` (1): real `Server` + scenario + Princess bots + WebSocket spectator; asserts movement and
    firing phases arrive, `seq` increases, board 16×17, both 'Meks, log, and changing unit state. ~3 s; 5/5 green runs.
- **Slim server-only dist** (`./gradlew :megamek:gatewayServerDist` → `megamek/build/gateway-server/`, ~53 MB:
  14 MB jar + ~37 MB libs + 2.6 MB data instead of the 865 MB data tree). Full bot games run from it with
  `java -Djava.awt.headless=true -jar MegaMekServer.jar …`, and also on a **51 MB jlink'd runtime (12 modules, no
  compiler/javadoc)** — so a JRE image is enough.

## (b) Partial or stubbed (SPIKE-TODO list)

| Item | State |
|---|---|
| Hidden information | The view is **omniscient**: no double-blind, hidden units or obscured reports. Fine for open arena spectating; a per-player filtered view is required before players use it. |
| Multi-board games | Only board 0 is serialized; `board.boardCount` reports the rest. |
| Savegame loaded by a Java client | Bridge re-attaches on a 2 s watch tick, so up to 2 s of frames can be missed. Fix: a "game replaced" hook in `TWGameManager.setGame`. Scenario loads use `GameBridge.syncNow()` and have no gap. |
| Server-side pacing (`--pace`) | Best effort only (the server pre-marks unit-less players done). The spectator page's playback queue is the real fix. |
| Deltas | Not done; full snapshot on every change (see bandwidth numbers in (f)). |
| Write path (players) | Not started (out of scope: read-only spike). |
| `-mail` option | Not available in the slim build (`jakarta.mail` dropped). |
| Checkstyle | Disabled for the gateway source sets (spike code). |

## (c) Blocked, and why

- **Docker image not built or run: there is no container runtime on this Mac** (no docker, podman, colima, OrbStack).
  `docker/gateway/Dockerfile` is written (multi-stage `eclipse-temurin:21-jdk` → `21-jre`, non-root, `EXPOSE 2346 8080`,
  mm-data via a BuildKit named context). Mitigation: I reproduced its build stage exactly — same ignore file, same
  mm-data slice, same Gradle command — in a scratch `/src/{megamek,mm-data}` layout and it produced the identical dist;
  the runtime stage is `COPY` + `java -jar`, which the jlink run covers. Still untested: the `COPY --from=mmdata`
  lines themselves (globs, paths with spaces), `groupadd/useradd` in the JRE image, the BuildKit cache mount.
- Nothing else blocked.

## (d) Exact commands

From the fork root (`megamek-fork/`), with `../mm-data` next to it:

```bash
git switch spike/web-gateway
```

Tests:

```bash
./gradlew :megamek:gatewayTest
```

Run from source (self-playing duel, restarted after each game):

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```

Open the spectator page: <http://localhost:8080/> (redirects to `/spectator-test.html`; add `?step=0` for live).

Slim server-only build, then run it headless:

```bash
./gradlew :megamek:gatewayServerDist
```

```bash
cd megamek/build/gateway-server && java -Djava.awt.headless=true -jar MegaMekServer.jar --scenario scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346
```

Plain dedicated server + gateway (Java clients connect to 2346 and set up a game; the browser watches it):

```bash
cd megamek/build/gateway-server && java -Djava.awt.headless=true -jar MegaMekServer.jar -port 2346
```

Headless spectator that prints every frame (Node 22+):

```bash
node megamek/gateway/tools/record-frames.mjs ws://localhost:8080/ws 60
```

Docker (untested — see (c)):

```bash
docker build -f docker/gateway/Dockerfile --build-context mmdata=../mm-data -t megamek-gateway .
```

```bash
docker run --rm -p 2346:2346 -p 8080:8080 megamek-gateway
```

## (e) The view-model schema as implemented

Source of truth: `megamek/gateway/src/megamek/gateway/ViewModel.java`; real example:
`megamek/gateway/docs/sample-state-frame.json`. Coordinates are MegaMek-native **0-based** (`x=3,y=11` is the Java
client's hex `0412`); flat-topped hexes in columns, odd columns half a hex lower; facing 0 = north, clockwise.

```jsonc
// on connect
{ "type": "hello", "protocol": "mm-spectator/0.1", "server": "MegaMek 0.51.01.5", "spectatorId": 3,
  "role": "spectator", "readOnly": true, "gameAttached": true }

// on every change (and right after hello)
{ "type": "state", "schemaVersion": 1, "seq": 41,              // seq: monotonic per gateway run
  "gameId": "uuid", "phase": "firing", "round": 3,             // phase = GamePhase enum, lower case
  "activePlayerId": 2, "activePlayer": "Blue Team",            // null outside turn-based phases
  "players": [ { "id": 2, "name": "Blue Team", "team": 3, "colour": "red", "bot": true, "observer": false } ],
  "board": { "id": 0, "name": "16x17 Grassland 2", "width": 16, "height": 17, "boardCount": 1,
    "hexes": [ { "x": 4, "y": 0, "elevation": 0, "terrain": ["ground_fluff:1", "water:1"] } ] },   // "name:level"
  "units": [ { "id": 101, "name": "Rifleman RFL-3N", "chassis": "Rifleman", "model": "RFL-3N", "unitType": "Mek",
      "ownerId": 1, "owner": "Red Team", "pos": { "x": 8, "y": 10 }, "boardId": 0,      // pos null if off-board
      "facing": 3, "secondaryFacing": 3, "elevation": 0, "tonnage": 60.0,
      "move": { "walk": 4, "run": 6, "jump": 0 },                                       // current MP (heat etc. applied)
      "armorRemaining": 110, "armorMax": 120, "internalRemaining": 99, "internalMax": 99, "heat": 5,
      "shutdown": false, "prone": false, "destroyed": false, "doomed": false,
      "deployed": true, "done": false, "removed": false,                               // removed = left the game
      "pilot": { "name": "Unnamed", "gunnery": 4, "piloting": 5, "hits": 0, "unconscious": false, "dead": false } } ],
  "log": [ { "round": 3, "text": "Rifleman RFL-3N (Red Team) fires ..." } ] }       // previous + current round, ≤150 lines

{ "type": "error", "code": "read-only" | "bad-json" | "no-state" | "snapshot-failed", "message": "..." }
{ "type": "pong" }
```

Deviations from the target schema: `turn` → **`round`** (MegaMek's word; "turn" is one player's move inside a phase),
0-based coordinates, terrain always `name:level`, plus the extra fields above.

## (f) The single most important finding

**The in-process listener architecture works with essentially zero engine surgery — but "server-only" can only mean
*headless and data-trimmed*, not *client-code-free*.**

- Reading the game needed one public hook, `Server.runUnderServerLock(Runnable)` (snapshots are taken under the
  same lock the packet pump holds, so a frame is never a half-applied packet). Everything else is new code in its own
  Gradle source set; Javalin never touches the desktop client's classpath.
- The engine model is entangled with the Swing client: per `jdeps`, **96 % of MegaMek's classes (3,650 / 3,808),
  including 695 of 740 `client.ui` classes and `ClientGUI`, are statically reachable from `Entity` alone**
  (e.g. `Server → PlayerColour`, `Report → GUIPreferences`). At runtime only 25 `client.ui` classes load, so the
  practical slimming levers are: headless JVM, a jlink/JRE runtime (`java.desktop` still required), dropping ~10 MB of
  never-loaded UI/PDF/SVG jars, and trimming data from 865 MB to a few MB. This corrects v0.3 §2.2 item 3 (a jar
  "excluding the client/UI code" is not achievable without a real untangling project).
- Bandwidth is a non-issue for the spike: a full snapshot is ~23 KB raw (75 % of it board hexes) but **~2.6 KB on the
  wire** because Jetty negotiates `permessage-deflate` by default. One whole duel was ~1.1 MB raw.
- Caveat for the next phase: spectating is the easy half. A player-facing gateway needs **per-player visibility
  filtering** (the view is omniscient today) and a **command path** into the server's packet handlers.

## (g) Recommended next steps

1. **Install a container runtime and run the Docker build** (≈15 min); fix whatever the `COPY --from=mmdata` lines
   need. Then a `docker-compose` with web + one `mm-server` container per match (v0.3 §2.4/§5.3).
2. **Split the board out of `state`** into a `board` frame sent on connect/change (cuts each state frame by ~75 %
   raw), then add `seq`-based unit deltas only if real games show a need.
3. **Per-player views:** build the view model through the same visibility rules the server uses when it filters
   entities/reports for a connection (double-blind, hidden units, obscured reports). Required before any player UI.
4. **Write path prototype:** accept one command (e.g. "end turn" / a simple move) from the browser and translate it
   into the same server-side handling a Java client packet gets, with the engine validating. This is the next real risk.
5. **Game-replaced hook** in `TWGameManager.setGame` so client-initiated savegame loads are seen instantly.
6. **Typed contract:** generate TypeScript types from `ViewModel` (or publish a JSON Schema) for the HTML5 client; keep
   the wire-contract test as the guard.
7. **Cross-play smoke test:** run the dist without `--bots`, join a seat from the Java client, and confirm the browser
   follows a human game (the seats-by-name path exists but was not exercised tonight).
8. If the image size matters: a jlink runtime (≈51 MB) on a distroless/Alpine base instead of `temurin:21-jre`.

---

### Commits on `spike/web-gateway`

| Commit | Milestone |
|---|---|
| `3dc44c031c` | 1 — Preflight notes and engine API map |
| `fee5d4834f` | 2 — Gateway skeleton (Javalin WebSocket + spectator test page) |
| `fd9334a58a` | 3 — JSON view model + unit tests (fallback harness) |
| `5d152f2255` | 4 — Live state from the dedicated server; scenario seeding with bots |
| `638edc8f14` | 5 — Slim server-only distribution + Dockerfile |
| `387a5d69a5` | 6 — End-to-end bot-game test; snapshot every phase/turn; attach right after load |
| (last) | Morning report + gateway README |

### Engine regression check

Because the spike touched one engine file (`Server.java`), I ran the existing engine tests for the server packages and
the scenario runner: `./gradlew :megamek:test --tests 'megamek.utilities.ScenarioGameRunnerTest' --tests 'megamek.server.*'`
→ **126 test classes, 1,053 tests, 0 failures, 0 errors.** The full engine suite (~18k tests) was not run tonight.
