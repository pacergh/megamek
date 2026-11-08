# Web client play — B4: critical and status alerts

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (B4).

## Wire
- `UnitView.crits: CritView[]` — `kind` (engine, gyro, sensors, life-support, cockpit, actuator, weapon, jammed,
  motive, immobile, turret, crew), `location`, `name`, `hits`; from critical slots and unit status.
- `State.events: EventView[]` (optional) — `round`, `index`, `kind` (crit, limb, section, ammo, shutdown, startup,
  pilot-hit, unconscious, conscious, pilot-killed, destroyed, crew, turret, motive), `unitId`, `text` (the report
  line); read from the engine's reports by message id (`EventExtractor`), no rules.

## Before / after
- **Before:** only `shutdown` / `prone` / `destroyed` / pilot flags; crits, explosions and pilot hits were lines
  somewhere in the log.
- **After:** each new critical event of the live game pops up over the board — "Critical hit — Marauder MAD-3R:
  CRITICAL HIT on Engine.", "Ammo explosion", "Unit destroyed", in red/orange/blue, fading after 5–10 s — and the
  unit keeps its damage as chips ("RA +PPC ✕", "Standard Gyro", "LA Lower Arm") in its panel plus a "⚠2" badge in the
  unit list. Joining mid-game or replaying never floods old alerts.

## Verified
- Live against looping bot duels: 29 alerts in ~90 s, correctly attributed (crit chains have no unit markup; they
  belong to the preceding damage line).
- Java: `EventExtractorTest` (kinds, attribution, roll outcomes, no-unit case), `ViewModelBuilderTest` (engine,
  actuator and weapon crits on a damaged Atlas; events from real engine `Report`s, also with subject-less lines as a
  seat sees them; wire field sets).
- TS: `test/alerts.test.ts` (alert feed show-once, cards on the captured frame, chip labels, list badge, old frames).
- Gates: client 211 tests, build green; `gatewayTest` green.
- Bundle: JS 121.09 → 123.77 kB (41.03 → 41.85 kB gzip); CSS 19.17 → 20.36 kB.
