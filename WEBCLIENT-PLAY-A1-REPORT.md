# Web client play — A1: step-by-step movement

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A1).

## Wire (no new command)
- `moveOptions` / `planMove` / `move`: optional `steps: string[]` — engine step types (`forwards`, `backwards`,
  `turn_left`, `turn_right`, laterals; stance and unjam steps for A4/A6), added with `MovePath.addStep`; `to` extends
  from the end of the steps.
- `movePlan`: `maxMp` (MP left = maxMp − mpUsed) and `rolls` (piloting rolls the path needs).
- `move` now clips the path to its legal part before sending, as the Java client does.

## Before / after
- **Before:** click a hex and the engine's path finder chose the whole route; MP used was shown, MP left was not.
- **After:** the whole-path click stays as the fast path, and you can also build the move one hex or turn at a time
  — W / S / R / Shift+R or ↑ Step, ↓ Back, ↶, ↷ — with "3 of 6 MP · 3 left" and any piloting roll after every step,
  Backspace (⌫) to take one back, a click to carry on from where the steps end, and Enter / Done to stop wherever
  you are. The strip says "Stepping: W forward, S back, R / Shift+R turn, Backspace takes a step back …".

## Verified
- Live test: stepped plans match a Java-built `MovePath`; a click leg from the stepped end; a smaller envelope after
  steps; `start_jump` refused; a two-step move with a mid-path stop applied by the server.
- By hand vs Princess (close duel): W W R Enter → the engine moved the Rifleman to 1512 facing SW (3 of 6 MP).
- TS: controller stepping test (requests, Done = Enter, undo, leg from steps, a step after a leg, illegal step).
- Gates: client 212 tests, build green; `gatewayTest` green (incl. `CrossPlayTest`).
- Bundle: JS 123.77 → 127.28 kB (41.85 → 42.81 kB gzip); CSS 20.36 → 20.49 kB.
