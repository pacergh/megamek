# Web client UX — U2: help & controls panel

Branch `feature/web-client-ux`. Decision log: `megamek/gateway/client/NOTES.md` (U2).

## What changed
- **"? Help"** in the guidance strip (and `?` / `H`) opens a panel listing every control, mouse and keyboard,
  grouped: Any time · Deployment · Movement · Firing · Physical attacks · Reports & end of round · The board ·
  Watching & replay · Your seat & leaving. Each playable phase starts with one line on what it is for. It opens at the
  current phase (marked "now"), stays non-modal so you can try a key while reading, and Esc closes it.
- **Single controls registry** (`src/guide/controls.ts`). The panel renders it, and the keyboard is bound from it:
  the key handler table in `main.ts` is typed from the registry, so a key without a help entry (or the reverse) is a
  compile error. This is the extension seam for new actions: one entry (+ a handler if it has keys).
- Phone width: the panel goes full screen; it carries the note that the UI isn't touch-optimised yet.

## Fixes found on the way
- Focus trap around Enter: closing help put focus on the ? button, so Enter reopened help. Focus now returns to what
  opened the panel (nothing for a key), toolbar buttons don't take focus on mouse clicks, clicking the board releases
  focus, and a game Enter no longer also "clicks" a mouse-focused header button.

## Verified
- Live (firing turn as Blackhearts): H opens at "Firing — now" with the phase's controls in order; Esc closes it and
  focus goes back to the page; no console errors.
- Gates: client 152 tests (13 new: registry + happy-dom panel tests), build green, `gatewayTest` green.
- Bundle: JS 94.43 → 104.99 kB raw (32.61 → 35.91 kB gzip), almost all of it help copy; CSS 11.57 → 13.07 kB.
