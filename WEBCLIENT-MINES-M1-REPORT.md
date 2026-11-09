# Web client M1 — secondary-target to-hit (split fire)

Branch `feature/web-client-mines`. Protocol bumped to `mm-spectator/0.9` here (one bump for the run).

## What was wrong
The browser's to-hit preview never counted other attacks declared this turn, so it never showed the secondary-target
modifier and never picked the primary target the way the engine does. Looking closer, the web client couldn't make a
multi-target declaration at all. `fire` sent every ticked weapon at **one** target and ended the unit's turn. There
were never "already declared" attacks for a preview to count. So the fix needed the Java firing display's queue, which
is why the contract changed. The brief expected it might not have to.

## What changed
- **Gateway.** `planAttack` takes `declared` (weapons held at other targets this turn). Before the engine computes
  to-hit, it adds them to the seat's game with `game.addAction`, in the order `fire` will send them, and marks their
  weapons as fired. This is what `FiringDisplay.fire` does. Afterwards it takes them out again.
  `Compute.getSecondaryTargetMod` then applies the modifier and picks the primary target. `attackPlan.targets` gives
  each target's engine role: `primary`, or the `modifier` and the engine's `reason`.
- **fire** takes `declared` too and sends one declaration. As `FiringDisplay.ready` does, attacks at targets in the
  forward arc (from the torso facing fired with) go first, then the rest.
- **Client.** `T` / **+ Target** holds the ticked weapons, with their aim or call. Click another enemy and its
  numbers include the held attacks. Orders marks "· primary target" / "· secondary target +1". Held targets get a
  dashed ring and a row with ✕. Clicking a held target brings it back with its weapons ticked. `Esc` takes targets
  back one at a time. **Fire** / **Done** sends everything ("Fire 3" counts held weapons; so does the heat
  projection).
- Clarity seam: a `fire-hold` registry line (help panel and README player guide), the `held` `PlanStep` with its
  sentence, a Done meaning ("Done · fire N"), the control, and live tests.

## Protocol delta (0.8 → 0.9, additive)
| | Added |
|---|---|
| requests | `planAttack.declared`, `fire.declared`: `DeclaredFire[]` (`targetId`, `weaponIds`, `aimAt?`, `called?`) |
| replies | `attackPlan.targets`: `TargetRole[]` (`targetId`, `primary`, `modifier`, `reason`) |

An older gateway's plan has no `targets` and would refuse `declared`, so the client only offers **+ Target** when
`targets` is present. This is tested.

## Before / after
| | Before | After |
|---|---|---|
| Targets per unit per turn | One | As many as the player holds, sent as one declaration |
| Second target's preview | No modifier (the server added it when resolving) | The engine's +1, with "secondary target modifier" in the row's reason |
| Primary target | Not shown; the preview always treated the shown target as primary | The engine's choice: the first target in the forward arc. One ahead beats one to the side even when declared second |
| Send order | n/a | Forward-arc targets first, as the Java client's Done does |

## Found on the way
This fork's **core rules module** makes a secondary target +1 outside the forward arc too
(`CoreRulesTarget.getSecondaryArcModifier()` returns 1). Total Warfare's returns 2. The live test first assumed +2
and failed. It now reads the value from `Game.rulesManager`, and the UI copy names no fixed number.

## Tests
- Client: 224 → 228. Covered: the split-fire controller flow (hold, then a second target sent with `declared`; roles
  shown; Esc; re-clicking a held target; Fire sends all), a 0.8 plan without `targets` offering no + Target, the
  `held` guidance and Done meaning, and the help order.
- Java: new **`SplitFireLiveTest`** (2 live tests) on the new scenario `GatewayTestSplitFire.mms`. It checks:
  - a weapon held at the Marauder makes every Shadow Hawk number +1;
  - the held weapon can't fire again, and the preview leaves the seat's game unchanged;
  - with both targets ahead, the one held first is primary;
  - a side target held first loses primary to the target ahead and takes the arc modifier;
  - fired as one declaration, **the server resolved every shot at the previewed number**.
- `./gradlew :megamek:gatewayTest`: 86 → **88 tests, 0 failures** (incl. `CrossPlayTest`).

## Bundle
JS 138.55 → 143.12 kB (46.29 → 47.61 kB gzip; +4.6 kB raw). CSS 21.24 → 21.54 kB.
