# Web client play — A2: torso twist / arm flip

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A2).

## Wire
- `planAttack`: optional `twist` (facing) and `flipArms` — the engine's to-hit as if twisted/flipped.
- `attackPlan`: `secondaryFacing`, `twists` (allowed facings), `canFlipArms`, `armsFlipped`, `arc` (forward-arc hexes
  from `ComputeArc`).
- `fire`: optional `flipArms` (→ `FlipArmsAction`); `twist` (→ `TorsoTwistAction`) existed but was unused.

## Before / after
- **Before:** the firing table showed the numbers for the torso as it was; no way to twist or flip.
- **After:** a Torso row — ↶ Twist, Ahead, Twist ↷, Flip arms (only what the engine allows) — recomputes every
  weapon's to-hit from that facing and tints the forward arc on the board; the attack goes with the twist or flip.

## Verified
- Live test (`PlayActionsLiveTest`): twist options include facing ± 1, the arc turns with a previewed twist, the
  seat's copy is restored after a preview, flipped arms make arm weapons impossible against a target ahead, and a
  fired twist is applied by the engine (the firing report shows the new torso facing).
- By hand vs Princess: Flip arms → four arm weapons "Impossible", torso lasers 6+; Fire twisted right → engine:
  Rifleman facing S, torso SW, 24 heat built up (the B3 gauge had projected 24).
- TS: controller tests (torso row, re-plan with `twist` / `flipArms`, fire carries them; no row when nothing is
  allowed).
- Gates: client 214 tests, build green; `gatewayTest` green.
- Bundle: JS 127.28 → 129.38 kB (42.81 → 43.52 kB gzip); CSS 20.49 → 20.70 kB.
