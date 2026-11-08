# Web client play — B2: initiative and turn order

Branch `feature/web-client-play`, protocol `mm-spectator/0.8`. Decision log: `megamek/gateway/client/NOTES.md` (B2).

## Wire (all optional on `state`, so older frames still render)
- `turns: TurnView[]` — `playerId`, `unitId` (unit-specific turns) — the engine's turn list for the phase.
- `turnIndex` — the turn being played.
- `initiative: InitiativeView[]` — `teamId`, `playerIds`, `unitId` (individual initiative), `rolls`, `text` (the
  engine's "8[9+-1 (-1 Crew)]"), `rank` (1 = won).

## Before / after
- **Before:** the header said "Acting: Starlight Racers"; who won initiative and the order were only in the log.
- **After:** at the start of the round and each turn phase a banner says who won and who moves first; the Players
  panel shows each side's roll (★ for the winner) and the turn order as chips; the strip adds "You move after
  Starlight Racers." / "2 of your units still to move this phase." This closes gap #1 of the UX report.
- Found live: Solaris bouts use **individual initiative**, so rolls are per unit; supported (`unitId`).

## Verified
- Live (Solaris sample bout, browser seat vs Princess): per-unit initiative with the engine's crew modifiers, the
  banner, the init tags, and "Your last unit to move this phase." on the strip.
- Tests: Java (turn list + index, team ranks vs the engine's compare, individual initiative per unit, wire field
  sets); TS (`test/turns.test.ts`: outlook, summary incl. tie-breaks and per-unit names, strip detail lines, Players
  panel chips; plus a guidance sweep for the new line).
- Gates: client 195 tests, build green; `gatewayTest` green.
- Bundle: JS 115.19 → 118.52 kB (39.03 → 40.20 kB gzip); CSS 17.17 → 17.92 kB.
