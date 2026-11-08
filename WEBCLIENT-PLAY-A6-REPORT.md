# Web client play — A6: stance (prone / stand up / hull down)

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (A6).

## Wire
- No new command: `go_prone`, `get_up`, `careful_stand`, `hull_down` are engine movement steps (A1's `steps`).
- `moveEnvelope.stances`: what the Java client's prone buttons would enable where the path ends.
- `UnitView.hullDown`.

## Before / after
- **Before:** a prone 'Mek could only stand up as part of a clicked path (the path finder adds it); no way to drop
  prone or go hull down.
- **After:** Orders offers **Go prone** / **Stand up** / **Careful stand** / **Hull down** as the rules allow; each is a
  step of the move with the engine's MP and piloting roll on the plan line ("Piloting roll 5: getting up"); a unit's
  panel says "hull down".

## Verified
- Live test: stances offered (go prone + hull down with the option), prone for 1 MP applied by the server, stand up
  offered from prone, next round standing up for 2 MP with a piloting roll, played by the engine.
- TS: controller test (stance buttons from the envelope, stand-up starts a new path, the roll shown, Enter sends).
- Not played by hand (covered by the live test).
- Gates: client 224 tests, build green; `gatewayTest` green.
- Bundle: JS 137.56 → 138.55 kB (45.87 → 46.29 kB gzip); CSS unchanged.
