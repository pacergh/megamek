# Client milestone C1 — wire upgrades + spectator richness

Branch `feature/web-client` (cut from `feature/spectator-client`). Protocol **`mm-spectator/0.2`**, state schema **2**.
Decision log: `megamek/gateway/client/NOTES.md` (section C1).

## What works
- **Separate `board` frame.** Every map's hexes travel in `{type:"board", revision, boards:[…]}`, sent on connect,
  on `resync` and when a map changes (always before the first `state` naming that revision). `state` keeps only
  `boards: [{id,name,width,height}]` plus `boardRevision`. In the duel a state frame went from ~23 KB to ~7 KB raw.
- **Terrain exits** on the wire (`"road:1@9"`, bit d = direction d). Roads and bridges follow the engine's exits;
  `cliff_top` sides are drawn as toothed cliff edges. Older gateways fall back to the neighbour guess.
- **Structured attacks** `state.attacks: [{round,index,kind,attackerId,targetId,target,weapon,toHit,roll,hit,damage,locations}]`,
  read from the engine's own reports (message ids, `data-entity-id` spans, `success`/`miss` markup) — no engine
  change, no rules. The board draws one fire line per attacker→target pair (hit/miss styling, `hits/shots · dmg`
  labels, both directions side by side), animates new attacks (tracer → hit flash with `-N` / miss puff), `F` toggles.
  The unit detail panel lists the unit's attacks of the round.
- **Victory**: `state.victory {draw, playerId, teamId, winners}` in the victory phase → banner "Victory — Red Team (team 2)".
- **All boards**: the board frame carries every map; the client shows tabs for multi-board games and draws units per board.

Verified live (in-app browser, looping Princess duel): roads/bridge from exits, fire lines and labels, the attack list
(matches the engine log line for line), the victory banner; no page errors (only the expected socket errors while
I restarted the gateway).

## Stubbed / not verified
- Multi-board rendering was not seen live (no multi-board scenario here); covered by `ViewModelBuilderTest` and
  the client's board-frame handling.
- Attack extraction covers weapon fire (incl. hex targets, impossible/automatic shots, AMS lines, damage transfer)
  and punches/kicks/frenzy/brush-off. Charges, DFAs, clubs, artillery landing next round and swarm attacks are not
  recognised yet (they still appear in the log). Hex-targeted attacks get no line (no unit to point at).

## How to run / test
```bash
./gradlew :megamek:gatewayTest
```
```bash
cd megamek/gateway/client && npm test && npm run build
```
```bash
./gradlew :megamek:runGateway -PgatewayBuildClient -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --loop --pace 1500 -port 2346"
```
Open <http://localhost:8080/?step=300>. `-PgatewayDumpAttacks=/path/file.json` makes the live test write the
structured attacks it saw, for eyeballing the parser.

Gates at commit: gatewayTest 22/22, client 69/69, build green; contract drift re-checked by mutating `AttackView`.

## Decisions (see NOTES)
Exits as a terrain-string suffix (one format); attacks from reports rather than an engine hook; current round only;
board frames bypass the playback queue and are kept by revision.

## Needs you
Nothing blocking.
