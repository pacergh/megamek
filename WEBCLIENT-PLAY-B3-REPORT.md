# Web client play — B3: heat readout

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (B3).

## Wire
- `UnitView.heatCapacity` (heat sunk per turn; null without heat tracking), `UnitView.heatBuildup` (this round so
  far), `WeaponOption.heat` (per shot, as the engine charges it). Java↔TS in lockstep; samples re-captured.

## Before / after
- **Before:** a heat number in the unit panel; the firing table had no heat at all.
- **After:** a heat gauge against the heat scale (zones, 14/19/30 ticks), "2 now + 21 this round − 20 sunk → about 3
  next turn", the effects in force ("Now: −1 MP · +1 to-hit"). In the firing phase the weapon table has a Heat column
  and the gauge follows the ticked weapons ("+ 12 planned … about 13 next turn"), warning in orange/red when the plan
  would mean a shutdown or ammo-explosion roll ("At 21: shutdown, avoid on 6+ · ammo explosion, avoid on 4+").
- The heat scale is display text (as the Java client's own heat-effects table); the server applies the real one.

## Verified
- Java: `ViewModelBuilderTest` (Atlas sinks 20, buildup), `SeatCommandTest` live (weapon heat from the engine).
- TS: `test/heat.test.ts` (scale vs the engine's thresholds, projection on the captured Marauder — 2 + 21 − 20 = 3,
  gauge text and warnings, old frames), controller test (heat column, planned heat follows the ticks).
- Gates: client 201 tests, build green; `gatewayTest` green.
- Bundle: JS 118.52 → 121.09 kB (40.20 → 41.03 kB gzip); CSS 17.92 → 19.17 kB.
