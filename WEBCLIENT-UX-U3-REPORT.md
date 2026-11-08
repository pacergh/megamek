# Web client UX — U3: action affordances & waiting states

Branch `feature/web-client-ux`. Decision log: `megamek/gateway/client/NOTES.md` (U3).

## What changed
- The guidance strip now carries labelled actions: **Undo** (= Esc), **Done** (= Enter) with what it means right
  now ("Done · deploy", "Done · move", "Done · enter", "Done · fire 3", "Done · attack", "Done · pass",
  "Done · next", "Done · ready"), **Leave game**, and **? Help**. Unavailable actions are greyed but keep a tooltip
  saying why ("Not your turn — waiting for Starlight Racers: Dex Orlov.", "Click an enemy to pick a target first — or
  No attack in Orders.").
- Leave game wires to what already existed: the launcher's `?return=` link when there is one, otherwise the seat's
  Leave. Spectators without a launcher don't get it.
- "It's your turn" (from U1): yellow strip + chip, yellow board frame, one flash at the start of the turn, ▶ in the
  tab title, and the enabled Done gets a yellow ring. No audio.

## Verified
- Live (firing turn as Blackhearts vs Princess): before choosing a target Undo/Done were greyed with reasons; clicking
  the Shadow Hawk gave "Done · fire 1" (AC/5 at 11+) and an enabled Undo; clicking **Done** in the strip fired — the
  engine resolved the AC/5 (11+, miss) — and the firing report showed "Done · next" with Undo explaining there is
  nothing to undo. Focus stayed on the page after the click.
- Gates: client 164 tests (12 new: `actions.test.ts` per phase/role, `controller.test.ts` driving the real
  controller), build green, `gatewayTest` green.
- Bundle: JS 104.99 → 109.24 kB raw (35.91 → 37.01 kB gzip); CSS 13.07 → 13.77 kB.

## Fix found on the way
- Clicking a hex other than the one being previewed briefly treated the preview's path as the plan; now the plan is
  kept only if it ends on the clicked hex (covered by the controller test).
