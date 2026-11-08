# Web client play — A5: charge, death from above, club, push

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A5).

## Wire
- `planMove` / `move`: optional `attack` (`charge` | `dfa`) and `targetId` — a movement path ending in the engine's
  CHARGE / DFA step with the target on it, as the Java client builds it.
- `movePlan.attack` (`MoveAttack`): kind, target, the engine's to-hit (or text and reason), damage dealt and taken.
- `planPhysical` / `physical`: a `club` option when the unit carries one; `push` as before. `punch-both` now matches
  the Java client (one BOTH action).

## Before / after
- **Before:** physical attacks were punch, kick and push only; no charge, no death from above, no clubs.
- **After:** in the movement phase, **Charge** / **DFA** then a click on an enemy shows "Charge Shadow Hawk SHD-2H:
  7+ · deals 22 · takes 6" (or why not) and Enter moves and declares it; in the physical phase a Hatchetman gets
  "club 9 dmg" next to punch, kick and push.

## Verified
- Live tests (`GatewayTestJumpers.mms`, `GatewayTestClub.mms`): charge and DFA previews and declarations accepted by
  the server; club and push offered, the club resolved and reported by the engine.
- TS: controller test (charge flow, illegal preview, Done = Enter, DFA forces jump gear).
- Not played by hand: a charge needs the opponent to have moved first (random order vs Princess).
- Gates: client 223 tests, build green; `gatewayTest` green.
- Bundle: JS 133.78 → 137.56 kB (44.93 → 45.87 kB gzip); CSS unchanged.
