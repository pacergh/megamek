# Web client play — A4: unjam, weapon modes and ammunition

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A4).

## Wire
- New commands: `setMode {unitId, weaponId, mode}` and `setAmmo {unitId, weaponId, ammoId}` → `ack`. Applied to the
  seat's copy, then `sendModeChange` / `sendAmmoChange`, as the Java client does.
- `WeaponOption`: `modes`, `mode`, `ammo` (`AmmoChoice`: `ammoId`, `name`, `shots`), `ammoId`, `jammed`.
- `moveEnvelope.canUnjam`; unjamming is the engine's `unjam_rac` movement step (A1's `steps`).

## Before / after
- **Before:** a jammed rotary AC stayed jammed; weapons fired in whatever mode and from whatever bin they had.
- **After:** **Unjam** in the movement phase when an autocannon is jammed; in the firing table, a mode menu (rotary AC
  rate of fire, Ultra/single, …) and an ammo menu (slug / cluster, …) per weapon that has a choice — the engine's
  to-hit and heat update after each change ("Rotary AC/5 6-shot: heat 6").

## Verified
- Live tests (`GatewayTestWeapons.mms`): mode switch with heat change and the server's weapon in the new mode; a bad
  mode refused; LB 10-X reloaded from its other bin on the server; a jammed rotary AC offered and sent for unjamming.
- By hand vs Princess: left rotary AC → 6-shot, heat 1 → 6 (engine numbers).
- TS: controller tests (menus send `setMode` / `setAmmo` then re-plan; jammed tag; Unjam sends the path + step).
- Gates: client 221 tests, build green; `gatewayTest` green.
- Bundle: JS 131.52 → 133.78 kB (44.27 → 44.93 kB gzip); CSS 21.00 → 21.24 kB.
- Not done: a vehicle's weapon-malfunction repair and turret unjam (firing-phase actions) — backlog.
