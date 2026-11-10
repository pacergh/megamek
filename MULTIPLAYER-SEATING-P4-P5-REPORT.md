# Multiplayer seating — P4 (observer mode) + P5 (live multi-seat bouts)

Fork commit `56e6f40f9e` (tests and records; the code is P1's). Never pushed. Full write-up:
`MULTIPLAYER-SEATING-REPORT.md` §4–5.

- **P4:** the watch link opens the existing read-only client; the gateway admits it only with the spectator token and
  refuses every command (`read-only`). Watched live in the token test, both seated bouts (41 / 195 state frames; 5/5
  commands refused each) and through the manager (148 frames; `pass` refused; a link-less stranger gets no feed).
- **P5:** `S7PvpSeatsLiveTest` — PvP 1v1 at The Highmount, both humans on their own join tokens: Kai won by ejection
  (`s7.bout-result/1`). `S7TeamSeatsLiveTest` — 2v2 at The Sortek, Kai and Dex human, Princess on Mara and Ivo:
  turn-limit draw at 10 (`s7.bout-result/2`, all four). Both humans deployed and acted from their own seats; nobody's
  seat went to Princess. Through the manager: a seated duel launched by the local orchestrator (8.1 s to grants), the
  links per member, Alice joined, then the humans left and Princess took both seats (deadline, then grace) and played
  it out; the dev server recorded the result from MegaMek. Records: `megamek/build/gateway-s7-seats/`.
