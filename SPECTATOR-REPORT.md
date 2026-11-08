# Spectator Client — Morning Report (2026-11-08)

Branch **`feature/spectator-client`**, cut from `spike/web-gateway`. Local commits only: nothing pushed, `main`
untouched. Decision log: [`megamek/gateway/client/NOTES.md`](megamek/gateway/client/NOTES.md). Build/run docs:
[`megamek/gateway/README.md`](megamek/gateway/README.md).

**Bottom line:** the throwaway test page is replaced by a real, read-only HTML5 spectator client. It is a Vite +
TypeScript SPA (~44 KB JS, 16.5 KB gzipped, no framework). The gateway serves it at `/` and it follows full Princess
bot games live. All five milestones are done and committed. **No wire-format change.** The only gateway edits are
serving the built files and an opt-in Gradle build step.

---

## (a) What renders end-to-end

I verified this against the slim server dist (`gatewayServerDist`, with the client inside `MegaMekServer.jar`)
running a looping Rifleman-vs-Marauder Princess duel, in the in-app browser. A passive DOM trace over about 2.5
games recorded:

- every phase from deployment to victory
- rounds 0–19
- the "Game over" and lobby banners
- the reset into the next game, with armor back to full
- an ejected pilot appearing
- **zero page errors**

What renders:

- **Board.** Canvas, in MegaMek's exact geometry: 84×72 hexes, columns 63 px apart, odd 0-based columns 36 px lower,
  `BoardView.HEX_POLY` outline, `Coords.xInDir/yInDir` neighbours, facing 0 = north, clockwise. Unit tests compare
  against straight ports of the Java methods.
  - Shading: an elevation colour ramp, plus contour lines on every hex side where the level drops (thicker for cliffs).
  - Terrain tinting and overlays from the `name:level` strings: water by depth, woods/jungle by density, rough,
    rubble, buildings, swamp, snow, fire, smoke and others.
  - Labels: MegaMek's 1-based hex numbers (`0412`), plus `L`/`D`/`B`/`Br` badges for level, depth, building and bridge.
  - Roads and bridges connect to neighbouring road hexes.
  - The board is cached as a bitmap (16×17 renders in about 15 ms) and redrawn only on demand.
  - Pan (drag), zoom (wheel at the cursor, buttons, `+`/`-`), pinch, and fit (double-click or `0`).
- **Units.** Each token shows:
  - owner colour (MegaMek's default `PlayerColour` RGB)
  - a facing wedge, plus a torso/turret bar when the secondary facing differs
  - a unit-type glyph (`M`, `T`, `V`, `BA`, …, `EJ` for ejected crews)
  - a heat badge, coloured by band
  - armor and internal-structure bars, and the model name when zoomed in
  - `SD`/`PR` pips for shutdown and prone; a grey token with a red X when destroyed or doomed
  - a dashed ring on the acting player's units that have not finished the phase

  Several units in one hex are offset into a stack. Movement and turns tween smoothly.
- **Detail panel.** Click a token or a list row to see:
  - chassis/model, owner, type, tonnage, id
  - hex number, x/y and facing
  - elevation
  - armor and internal current/max bars
  - heat
  - walk/run/jump MP
  - pilot name, gunnery/piloting, and pilot hits as six boxes
  - status flags

  The selection survives new frames.
- **Chrome.**
  - Header: phase · round · acting player.
  - Connection state with ping latency and a reconnect backoff. Hovering shows the server version and protocol.
  - A Resync button, and gateway `error` frames shown as toasts.
  - Player list with team, bot/observer tags and surviving units.
  - **Whole-game log:** the client keeps every round the gateway's two-round window has carried. Section headers are
    highlighted and the log follows the tail.
- **Playback queue.** `?step=ms`: default 700, `0` = live (the test page's behaviour). Controls: pause (space),
  single step (→), "Live ⏭" to skip the backlog (L), and a pace selector. A frame that arrives after a quiet spell
  shows at once, so slow human games get no added delay.
- **Typed contract.** `client/src/protocol.ts` is checked by `client/test/contract.test.ts`, which parses
  `ViewModel.java` (field names, order, basic types, nullability style), the Java wire-contract test's field sets,
  `Frames.java` (hello/error/pong, protocol id) and `SCHEMA_VERSION`, and validates `docs/sample-state-frame.json`.
  `npm run build` runs it, so Java-side drift fails the client build. I confirmed this by temporarily mutating
  `ViewModel.java` and `ViewModelBuilderTest.java`: both failed. Dev builds also warn in the console if a live frame
  doesn't match.
- **Serving.** `/` serves the client when it has been built, and falls back to the old redirect when it hasn't.
  `/spectator-test.html` still works; I checked it live against the new gateway. A new Java test covers both
  branches. `./gradlew :megamek:gatewayTest` → **11/11 green**; client tests → **51/51 green**.
- **Phone width (375 px).** The header wraps, the board takes 70 % of the viewport height and the panels stack below.

## (b) Partial or stubbed

| Item | State |
|---|---|
| Road/bridge direction | The wire carries no terrain exits, so roads and bridges join any neighbouring road, bridge or pavement hex. This is correct on the sample map, but could differ from the Java client on maps with deliberate non-connecting exits. |
| Multi-board games | Only board 0 is on the wire, so only board 0 is drawn. The title says "showing board 1 of N". |
| Attacks, weapon fire, damage events | Shown only as log text. There are no fire lines or hit effects on the board: the wire has no structured attack data. |
| Victory details | Only a "Game over" banner. The wire doesn't say who won. |
| Unit art | Glyph tokens, not MegaMek's unit icons. Bundling those needs a licensing check (`LICENSE.assets`). |
| Hidden information | Inherited: the gateway view is omniscient. Fine for spectating, not for players. |
| Replay/scrub | There is no history buffer beyond the live queue. |
| Out-of-order frames | Gateway ordering fixed (see (e) 1); a rare engine-side race remains in round 1 of `--loop` restarts. |

## (c) Blocked

Nothing in the client track was blocked. Two notes:

- The in-app preview pane's `.claude/launch.json` start didn't come up (a tooling quirk with the path containing
  spaces). I ran Vite from a shell instead. The project is not affected.
- Docker still can't be tested on this Mac; that is unchanged from the gateway report.

## (d) Exact commands

From the fork root (`megamek-fork/`), with `../mm-data` next to it:

```bash
git switch feature/spectator-client
```

Build the client (type check + contract tests + Vite build → `megamek/gateway/client/dist/`):

```bash
cd megamek/gateway/client && npm ci && npm run build && cd ../../..
```

Or build it through Gradle:

```bash
./gradlew :megamek:buildSpectatorClient
```

Run a self-playing duel with the gateway serving the client. Add `-PgatewayBuildClient` to build the client first.

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```

Open <http://localhost:8080/>. Variants: `?step=0` for live, `?step=300` for faster playback, `?catchup=0` for strict
pacing, `?demo` for no server. The old page is at <http://localhost:8080/spectator-test.html>.

Run the same game from the slim headless dist, which has the client inside the jar:

```bash
./gradlew :megamek:gatewayServerDist
```

```bash
cd megamek/build/gateway-server && java -Djava.awt.headless=true -jar MegaMekServer.jar --scenario scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346
```

For client development with hot reload, keep a gateway running on 8080, then open <http://localhost:5173/>:

```bash
cd megamek/gateway/client && npm run dev
```

Tests:

```bash
./gradlew :megamek:gatewayTest
```

```bash
cd megamek/gateway/client && npm test
```

## (e) Recommendations for the gateway (none implemented — each is the gateway's call)

1. ~~**Frame ordering bug.**~~ **Fixed in a follow-up commit, with no wire change.** `seq` order did not always match
   game order. Live, seq 410 `end_report` arrived before seq 411 `physical`, then `end_report` came again at seq 414.

   The cause was in `GameBridge`. A debounced snapshot waited for the server lock while the game thread queued
   immediate phase snapshots. The debounced one was then published first, ahead of snapshots of older states.

   The fix: every snapshot is stamped as soon as it has read the game. The debounced publish now queues on the FIFO
   executor behind the immediate snapshots, and a snapshot older than the last published one is dropped.
   `GameBridgeOrderingTest` reproduces the race deterministically: it failed with
   `[end_report, physical, end, end_report]` before the fix and passes after it.

   Live check (diagnostic logging, since removed): over 16 looping games, every frame was published in read order.

   **Remaining, engine-side (not fixed):** `Server`'s connection listener calls `disconnected(player)` on that
   connection's own thread, outside `serverLock`. With `--loop`, the previous game's clients disconnect late, so the
   engine advances the new game's first round from a `Connection N` thread at the same time as the Packet Pump. In
   about 1 of every 8 restarted games this shows up as a stray phase in round 1, e.g. `pre_firing` →
   `offboard_report` → `pre_firing`. The gateway faithfully reports what it reads. The fix belongs in
   `Server.disconnected` (take `serverLock`), which is an engine change.
2. **Separate `board` frame (wire change).** Send `{"type":"board", ...}` on connect and whenever the board changes,
   and drop `board.hexes` from `state`. Hexes are about 75 % of every state frame. The client already caches the
   board by content hash, so it can take either form during a transition. Bump the protocol to `mm-spectator/0.2`.
3. **Terrain exits (additive wire change).** For example `"road:1@0x15"`, or a separate `exits` map. Roads, bridges,
   buildings and cliff tops would then render exactly as in the Java client, without guessing from neighbours.
4. **Structured events (additive).** `attacks: [{attackerId, targetId, weapon, hit, damage, location}]` per frame, or
   per phase. This would let the board draw fire lines and hit flashes instead of leaving them to the log.
5. **Victory info.** Winning player/team ids on the `victory` phase.
6. **All boards** (`boards: [...]` plus each unit's `boardId`, which is already sent) for multi-map games.
7. **Small fixes.** Send `charset=utf-8` on `/` (Javalin's `ctx.html` sends bare `text/html`; the page declares
   UTF-8 itself, so this is cosmetic). Consider long-lived `Cache-Control` for the hashed `assets/*` files.

## (f) Recommended next steps (client)

1. The `board` frame (2): small, and it cuts per-frame work on both ends. Consider the engine-side
   `Server.disconnected` locking fix noted under 1.
2. Fire lines and damage flashes, from structured events (4) or, as a stopgap, by parsing the "X fires Y at Z" log
   lines.
3. A replay buffer and scrubber (keep the last N frames per game); the playback queue is already the natural home.
4. Unit icons from MegaMek's art after a `LICENSE.assets` review, with the glyph tokens as the fallback.
5. Per-player filtered views (gateway) before any player-facing client. This track stayed read-only by design.

---

### Commits on `feature/spectator-client`

| Commit | Milestone |
|---|---|
| `078cddcd93` | 1 — Vite + TS scaffold and typed wire contract (contract test against the Java sources) |
| `3646ce297b` | 2 — Canvas hex board in MegaMek's exact geometry |
| `7fa696c0c1` | 3 — Unit tokens and unit detail panel |
| `df1784a518` | 4 — Header, players, game log, playback queue |
| `a979ad2896` | 5 — Gateway serves the built client at `/`; live verification; README |
| `460e62534c` | This report |
| (follow-up) | GameBridge publishes frames in game order (+ `GameBridgeOrderingTest`) |
