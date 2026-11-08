# Web client UX — U1: phase guidance strip

Branch `feature/web-client-ux` (from `feature/quickstart`). Decision log: `megamek/gateway/client/NOTES.md`
("UX clarity pass").

## What changed
- A persistent **"what to do now" strip** under the header (`src/guide/strip.ts`), always visible, driven by the
  live phase, whose turn it is and this connection's role. A chip ("Your turn", "Press Done", "Waiting", "Watching",
  "Replay", "Game over", "Offline") and one instruction with key caps.
- All the wording lives in one map, `GUIDE_TEXT` in `src/guide/guidance.ts` (`[Key]`, `**bold**`, `{var}` markup).
- Your turn is unmistakable: yellow strip + chip, a yellow frame round the board, a one-off flash when the turn starts
  (no audio; respects `prefers-reduced-motion`). It replaces the header's small "Your turn" badge.

## Deployment, before / after
- **Before:** the board appeared, the header said "movement", and the Orders panel said "Wolverine WVR-6R enters the
  map this turn: click a highlighted deployment hex." — in a side panel, with faint highlights.
- **After:** the strip reads **"Place your 'Mech — click a highlighted hex in your deployment zone, press R to turn
  it, Enter to confirm."**, the deployment hexes are tinted and outlined, and after the click it reads "Turn
  Wolverine WVR-6R with R / Shift+R, then Enter or Done to enter there and stop — or click a coloured hex to move on
  in. Esc picks another hex." Enter now does exactly that.
- Found live: the Solaris bouts have no deployment *phase*; units walk on in the first movement phase. Both paths
  get the same instruction.

## Fixes found on the way
- Enter with only a hover preview sent a move with no destination (= stand still). Now it needs a clicked hex.
- Enter in a phase the client has no orders for passes (it did nothing).

## Verified
- Live: gateway on the Solaris sample bout, the browser as Blackhearts, Princess (`runJavaSeat`) as Starlight.
  Initiative report → "Press Done" → Enter → movement walk-on → click a deployment hex → R → Enter: the engine placed
  the Wolverine at 0801; firing turn then read "Fire with Wolverine WVR-6R — click an enemy…". Spectator view: "You're
  watching. Use the slider to replay, or choose a side in Play as to play."
- Gates: client 139 tests (16 new), `npm run build` green, `./gradlew :megamek:gatewayTest` green.
- Bundle: JS 85.12 → 94.43 kB raw (29.45 → 32.61 kB gzip); CSS 9.88 → 11.57 kB.
