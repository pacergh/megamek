# Sample Solaris VII team bout — `s7.scenario-input/3` (2v2)

What the Solaris VII campaign manager's scenario generator writes for a 2v2 under contract `/3`: the generated
`scenario.mms` and `scenario-input.json`. `/3` carries each side as a list of `units`, each a combatant with its own
MMS faction (= MegaMek player), unit and `/2` pilot line (SPAs included); a side may name a board deployment `zone`.
Both files are the manager's output only (no manager code); the manager pins byte-identical copies in its
`tests/fixtures/s7-sample-bout-v3-team/` and checks they match these.

- **Side A (MMS team 1):** Kai Vance (Wolverine WVR-6R, the `/2` sample's SPAs) and Mara Quist (Centurion CN9-A).
- **Side B (MMS team 2):** Dex Orlov (Shadow Hawk SHD-2H) and Ivo Brandt (Hunchback HBK-4G, a declared Princess).

The gateway answers a `/3` bout with `s7.bout-result/2` (see `../s7-sample-bout-result-v2.json`).

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout-v3-team/scenario.mms --bots --rounds 30 -port 2346"
```
