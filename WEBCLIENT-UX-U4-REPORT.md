# Web client UX — U4: first-visit onboarding (coach marks)

Branch `feature/web-client-ux`. Decision log: `megamek/gateway/client/NOTES.md` (U4).

## What changed
- On a first visit, once the board is up, the page dims and four numbered yellow rings mark **(1) the guidance
  strip, (2) the board, (3) the orders area** (Orders panel when seated; the Play as picker or the side panels when
  watching) **and (4) ? Help**, with one card: "Welcome — four things to know", a line for each, "Don't show this
  again" (ticked) and **Got it**.
- Remembered in `localStorage` (`mm.tour.seen`); every access is wrapped, so blocked storage only means the tour may
  show again. `?tour=0` suppresses it. The help panel has "Show the intro tour again".
- Accessible: dialog role with `aria-modal`, focus on Got it, Tab kept on the card, Esc closes; the tour's keys never
  reach the game.

## Verified
- Live (Blackhearts seat, fresh browser storage): the tour appeared after the seat joined, rings round the strip,
  board, Orders panel and Help; Got it stored `mm.tour.seen=1`; a reload did not show it again; "Show the intro tour
  again" from help re-opened it with focus on Got it; Esc closed it and left the plan alone. No console errors.
- Gates: client 170 tests (6 new), build green, `gatewayTest` green.
- Bundle: JS 109.24 → 112.65 kB raw (37.01 → 38.16 kB gzip); CSS 13.77 → 15.02 kB.
