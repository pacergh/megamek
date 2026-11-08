# Web client play — B1: damage by location

Branch `feature/web-client-play` (from `feature/web-client-ux`). Protocol **`mm-spectator/0.8`** (bumped here, once
for the whole run). Decision log: `megamek/gateway/client/NOTES.md` ("Battlefield readout + player actions").

## Wire
- `UnitView.locations: LocationView[]` — `abbr`, `name`, `armor`, `armorMax`, `rear`, `rearMax` (null without rear
  armor), `internal`, `internalMax`, `destroyed`. Built from `Entity.getArmor/getOArmor(loc, rear)`,
  `hasRearArmor`, `getInternal/getOInternal`, `isLocationBlownOff` and `IArmorState`; no rules.
- In lockstep: `ViewModel.java`, `protocol.ts` (interface + descriptor), the Java wire-contract test's field sets and
  the TS contract test's node map. Additive: older frames without `locations` still render.
- Samples re-captured from a live bot game with the new `tools/capture-sample.mjs`.

## Before / after
- **Before:** one armor bar and one structure bar per unit ("Armor 90 / 120").
- **After:** a paper doll per 'Mek — HD over LA LT CT RT RA over LL RL — each cell with armor, rear armor and
  structure, coloured by damage (green, amber, orange, red once structure is hit, grey when destroyed); tooltips spell
  it out ("Right Torso: armor 5/15, rear 2/5, structure 14/14"). Shown for the selected unit and in a hover card when
  the pointer is over any unit on the board. Non-'Meks get the same cells as a list.

## Tests
- Java (`ViewModelBuilderTest`): per-location abbreviations in engine order, the fixture's −5 centre-torso armor,
  rear armor present only on torsos, per-location sums equal the unit totals, a destroyed location reads 0 and
  `destroyed`; the wire-contract field set for `LocationView`.
- TS (`test/locations.test.ts`): layout detection, damage tones, the captured Rifleman's cells match the frame's
  numbers, picking locations (and not destroyed ones), an old frame renders no readout.
- Gates: client 181 tests, build green; `gatewayTest` green.
- Bundle: JS 112.81 → 115.19 kB (38.20 → 39.03 kB gzip); CSS 15.64 → 17.17 kB.
