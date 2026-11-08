# Client milestone C6 — robustness, engine fixes & polish

Branch `feature/web-client`. Decision log: `megamek/gateway/client/NOTES.md` (C6).

## Engine fixes (`megamek/src/megamek/server/Server.java`, `AutosaveService.java`)
Engine tests: `./gradlew :megamek:test --tests 'megamek.server.*' --tests 'megamek.utilities.ScenarioGameRunnerTest'`
→ 127 classes, **1,055 tests, 0 failures** (incl. the new `AutosaveServiceTest`).
1. `Server.disconnected(Player)` takes `serverLock` (then `GAME_LOCK`, the pump's lock order) — the race from the
   spectator report (a late disconnect advancing the next game's round 1 alongside the packet pump).
2. Packets handled "immediately" on connection threads (`CLIENT_NAME`, `CLIENT_VERSIONS`, `CHAT`, `CLOSE_CONNECTION`)
   now take `serverLock` too; they raced the pump whenever a player (re)joined mid-phase or sent a chat command.
3. **Lost wake-up in the packet pump** (found chasing the intermittent seat-test stall): a packet queued between the
   pump's empty check and its `wait()` stayed unprocessed until another packet arrived, so a game where everyone waits
   on the server could stall. The wait now re-checks under the monitor.
4. `AutosaveService`: same-round, same-second autosaves looped forever holding the server lock; now suffixed `-2`, …

## Client / gateway
- **Reconnect/resume:** auto-reconnect resumes the seat by token (gateway keeps it 120 s), stale tokens fall back to
  `?seat=`, pending requests are cancelled on disconnect. Verified live (simulated drop against a Java seat).
- **Replay buffer + scrubber:** the whole current game (600 frames) is kept; header slider, ← / →, L for live; a replay
  banner; orders always follow the live game. Verified live.
- **Performance (measured):** render 0.26 ms avg / 0.4 ms p95 per frame, 7.5 KB per state frame, ~3 MB heap — no
  change needed. Hashed assets cached `immutable`; `/` served with `charset=utf-8`.
- **Unit icons: not bundled.** The asset license is CC-BY-NC-SA-4.0 (the top-level LICENSE prose also says
  CC-BY-NC-4.0), the non-commercial clause depends on how the platform will run, and the art has no per-file credits;
  not clearly cleared, so the glyph tokens stay (see "Needs you").
- `CrossPlayTest` ends a stalemate after 20 rounds with the engine's `/victory`, as the bot loop does.

Gates at commit: gatewayTest 31/31 (5 consecutive full runs since the engine fixes without the seat-test stall;
one earlier cross-play run hit a 75-round stalemate, now handled), client 115/115, build green, engine server tests
1,055/1,055.

## Needs you
- **Unit art licensing:** confirm whether the web platform is strictly non-commercial and how CC-BY-NC-SA attribution
  should appear (or ask the MegaMek team). With that, serving icons from the operator's own mm-data at runtime (not
  bundled in the client) is a small follow-up.
- The engine fixes are local to this fork; they are upstreamable (each is small and independent).
