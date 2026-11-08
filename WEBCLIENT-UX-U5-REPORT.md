# Web client UX — U5: accessibility, polish, docs

Branch `feature/web-client-ux`. Decision log: `megamek/gateway/client/NOTES.md` (U5).

## What changed
- Keyboard: logical focus order (header → strip actions → board buttons → panels), visible focus rings,
  `aria-keyshortcuts`, disabled actions still focusable with their reason. Board hexes remain mouse-only.
- ARIA: strip = labelled region + one polite live region; help = labelled non-modal dialog with an
  `aria-expanded` toggle; tour = modal dialog.
- Contrast: the client is dark-only (there is no light treatment to check). All new colour pairs measured ≥ 5.1:1
  (WCAG AA); high-contrast (`forced-colors`) and reduced-motion support added.
- Phone width: fixed a pre-existing header overflow (~430 px on a 375 px screen); strip, help and tour verified at
  375×812.
- Tour copy for spectators corrected (no Done/Undo; "Play as" only when a seat is open).
- **Player guide** in `megamek/gateway/README.md`, mirroring the in-app help, with the touch note ("works at phone
  width, but isn't touch-optimised yet"). A test keeps it in step with the controls registry.

## Verified
- Live at 375×812: no horizontal overflow, strip readable with its four buttons, help full screen at "now", tour card
  fits; Enter on the focused Got it dismissed and remembered it without reaching the game. Desktop tab order checked.
  Spectator tab: "Watching" strip, only ? Help shown, tour pointing at the side panels.
- Gates: client 174 tests (4 new), build green, `gatewayTest` green (66/66). One run in between failed
  `CrossPlayTest` ("the browser played several turns: 3"): Blue's Marauder won by combat in round 1, before the
  scripted browser seat had sent the 6 orders the test asks for. That is a dice outcome in a pre-existing test which
  doesn't load the web client (no Java or wire change on this branch). Three runs of it alone and a full re-run all
  passed.
- Bundle: JS 112.65 → 112.81 kB raw (38.16 → 38.20 kB gzip); CSS 15.02 → 15.64 kB.
