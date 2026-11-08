# Client milestone C2 — per-player filtered views

Branch `feature/web-client`. Protocol **`mm-spectator/0.3`**. Decision log: `megamek/gateway/client/NOTES.md` (C2).

## What works
- **Connection roles.** Every WebSocket connection is a spectator (the omniscient feed) until it takes a seat with
  `join {player | playerId, key?}`; it then follows that player's own feed. `resume {token}` re-attaches after a
  reload or dropped connection; `leave` gives the seat back. `--no-spectators` disables the omniscient feed for
  hidden-information games; `--seat-key` protects seats (MegaMek has no connection password).
- **Filtering is the server's own.** A seat is a regular engine `Client` connected to the server over loopback under
  the player's name — exactly what a Java client is. The server sends it the double-blind/hidden-unit-filtered
  entities and obscured reports, and the gateway builds the player's view from that client's game. No visibility
  rule is re-implemented, and the server's private filter methods (which have side effects) are not called.
- **Seat rules are the server's**: only ghost players can be taken; a taken seat is refused (`seat-taken`).
- **Client**: "Play as" picker of open seats (+ seat key field when needed), "Playing as X · Leave", "Your turn"
  badge, ▶ in the title on your turn, seat token per tab so a reload resumes, `?seat=Red%20Team` joins on load.
- Client feedback requests (AMS, domino, hidden PBS, TAG) are answered with the engine's defaults so a browser seat
  never stalls the game.

Verified live in the in-app browser (human test duel): picker lists the three open seats → Play as Red → "Playing
as Red Team", title "MegaMek Red Team"; reload → seat resumed from the token; Leave → seat open again.

## Tests
- `PlayerSeatViewTest` (real server, double-blind + pitch-black night, 'Meks in opposite corners): the spectator
  sees both units; **Red's seat sees only the Rifleman, Blue's only the Marauder**; seats get the board frame and the
  server's game id. Second test: a seat can be taken once (`seat-taken`), `no-such-seat`, resume by token,
  `bad-token`, leave → takeable again.
- `GatewayServerTest`: spectators disabled → no frames until seated, `/state` hidden; `join` without an engine →
  `no-seats`.
- Client: seat helpers (open seats, resume-vs-join, storage that throws), `Playback.clear`.
- Gates at commit: gatewayTest 25/25, client 75/75, build green.

## Stubbed / decisions
- Seat auth is "anyone who can reach the gateway may take a ghost seat" (plus the optional key) — the same trust model
  as MegaMek's own port. A production deployment needs real accounts mapped to seats.
- Client feedback requests use engine defaults rather than asking the browser (could be surfaced in the UI later).

## Needs you
- **Engine bug found (not yet fixed):** `AutosaveService.getAutosaveFilename` spins forever holding the server lock
  when an autosave of the same round already exists with the same-second timestamp. Tests disable round autosaves;
  the fix is scheduled for C6 with the `Server.disconnected` locking fix.
