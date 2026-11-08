# Web client play — A3: aimed and called shots

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A3).

## Wire
- `planAttack` / `fire`: optional `aimAt` (target location) and `called` (`high` / `low` / `left` / `right`).
- `attackPlan`: `aimMode` (`none` / `immobile` / `targeting-computer`), `aimable` (locations the Java client offers),
  `aimAt`, `calls` (allowed called shots), `called`; `WeaponOption.aimable`.
- Fired: aimed weapons carry `setAimedLocation` / `setAimingMode`; called shots go out as `sendCalledShotChange`
  before the attack, as the Java client does.

## Before / after
- **Before:** no way to aim or call a shot.
- **After:** against a target that can't move (or with a targeting computer in aimed mode) the firing panel shows the
  target's paper doll; click a location to aim there and the engine's numbers follow (✓ on the weapons that can aim).
  With the TacOps called-shots option: High / Low / Left / Right buttons (+3). The server enforces the rest.

## Verified
- Live tests: aimed shot at a shut-down Marauder's head — `immobile` mode, HD/CT aimable, numbers change, and the
  engine resolved the attack at the planned aimed number; called shot high — +3 on every weapon, resolved at the
  planned number; the seat's copy is uncalled after a preview.
- TS: controller tests (pick HD on the doll → `aimAt`, ✓ marks, fire carries it; a call replaces an aim and fires).
- Not played by hand: the dev gateway can't start with a shut-down target or the option on (covered live in tests).
- Gates: client 216 tests, build green; `gatewayTest` green.
- Bundle: JS 129.38 → 131.52 kB (43.52 → 44.27 kB gzip); CSS 20.70 → 21.00 kB.
