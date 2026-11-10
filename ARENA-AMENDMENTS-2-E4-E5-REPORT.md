# Arena amendments II — E4 + E5 report

**2026-11-10.** Fork `666cb92c79` (E4), `5c628b9f17` (E5) · manager `ea0dd10` (E4).

- **E4.** The join window is now **5 minutes** by default (`MEGAMEK_JOIN_DEADLINE_SECONDS` overrides). The GM, or a
  runner of a stable in the bout, gets **Start now** in the live Participants panel: the manager writes
  `s7.seat-start/1` beside the seat-request; the gateway's seat fallback sees it within half a second and gives
  Princess every unclaimed seat at once, leaving held seats human. Proven by `S7StartNowLiveTest` (fork), Postgres
  tests (manager), and live through the manager on a real MegaMek bout (Bob's empty seat to Princess one second after
  the press; Alice's held seat stayed hers). Details: `ARENA-AMENDMENTS-2-REPORT.md` §4.
- **E5.** `./gradlew :megamek:renderS7ArenaBoards` renders all 25 arena boards headless with MegaMek's own board view
  and tileset (1,029–1,362 px wide) into `megamek/build/s7-arena-renders/` with `manifest.json`; copied to
  `solaris-vii-platform-project/outputs/_arena_tiles/`. Ishiyama is one sample layout. Details: §5.
