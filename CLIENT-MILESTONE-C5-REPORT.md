# Client milestone C5 — cross-play verification

Branch `feature/web-client`. Decision log: `megamek/gateway/client/NOTES.md` (C5).

## What was verified
1. **A full game, automated** — `CrossPlayTest`: one seat taken over TCP *by player name* by a Java client (Princess
   `BotClient`, a `megamek.client.Client` sending the same packets as the Swing client), the other by a browser seat
   over WebSocket playing with exactly the Orders UI's commands. Played **to victory** every run (3–5 rounds, 9–12
   browser orders; the Marauder side has won each time so far). The browser saw the Java client's 'Mek move, the Java
   client's own game followed its moves, and the browser, the spectator feed and the server agree on the result.
   Each run writes `megamek/build/crossplay-summary.txt`.
2. **Live, two JVMs** — the gateway server and `runJavaSeat` (new `JavaSeatMain`: Princess in its own JVM taking
   "Blue Team" by name), with the in-app browser as Red playing by real clicks: plan/move, the Java side moves, Red
   fires six weapons (engine to-hit 5+/7+), the Java side fires five back (PPC hit for 10), and the browser's own view
   shows both sides' attacks.
3. **The real Swing client** — started with `-client -server 127.0.0.1 -port 2346 -player_name "Blue Team"`, it took
   Blue's seat as a human (not ghost, not bot); the browser joined Red, pressed Done through the report phases and
   then showed "movement — waiting for Blue Team". Playing the Swing side needs a person at the window (no desktop
   automation in this environment).

## Fixes
- The seats-by-name path needed no change: a Java client takes a ghost seat by name next to browser seats.
- Victory banner: bots disconnect the instant the game ends, so the winner's name was missing from the victory
  frame; the client now names the winning team from players seen earlier in the game (`victory.ts`, tested).
- The acting player is only marked during turn phases (the engine leaves the last turn set in report phases).
- Documentation: the Swing client's flag is `-player_name` (my first attempt with `-playername` failed).

## Exact repro
From the fork root, with `../mm-data` next to it:
```bash
./gradlew :megamek:runGateway -PgatewayBuildClient -PgatewayArgs="--scenario gateway/scenarios/GatewayTestCloseDuel.mms -port 2346"
```
Browser seat: open <http://localhost:8080/?seat=Red%20Team>. Java seat, either a human:
```bash
./gradlew :megamek:run --args='-client -server 127.0.0.1 -port 2346 -player_name "Blue Team"'
```
or Princess in its own JVM:
```bash
./gradlew :megamek:runJavaSeat -PjavaSeatArgs="--port 2346 --name Blue_Team"
```
Automated full game:
```bash
./gradlew :megamek:gatewayTest --tests 'megamek.gateway.CrossPlayTest'
```

## Known issue (carried into C6)
`PlayerSeatViewTest` occasionally stalls in `set_artillery_auto_hit_hexes` with every player marked done (seen 2× in
~10 full-suite runs; never alone). The server does not advance although all are done; I could not capture a thread
dump during the stall yet. It looks engine-side (C6 includes the `Server.disconnected` locking race).

Gates at commit: gatewayTest 31/31 (this run), client 112/112, build green.
