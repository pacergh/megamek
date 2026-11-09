# Sample Solaris VII campaign bout — `s7.scenario-input/2`

What the Solaris VII campaign manager's scenario generator writes for a bout under contract `/2`: the generated
`scenario.mms` and, beside it, `scenario-input.json`. `/2` is `/1` plus each pilot's `spas` — the MegaMek Special
Pilot Abilities (pilot-option keys, a level, and a choice for choice SPAs) the pilot's class features and feats map to.
Both files are the manager's output only (no manager code); the manager pins byte-identical copies in its
`tests/fixtures/s7-sample-bout-v2/` and checks they match these. The `/1` sample (`../s7-sample-bout/`) stays, since
the gateway still loads `/1`.

- **Side A, Kai Vance** (a MechWarrior 9 Marksman / Scout 10 Recon-Pilot multiclass): `atow_combat_sense`,
  `eagle_eyes`, `hot_dog`, `human_tro` (`Mek`), `sniper`.
- **Side B, Dex Orlov** (a MechWarrior 6 Gladiator): `melee_master`, `melee_specialist`.

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout-v2/scenario.mms --bots --rounds 30 -port 2346"
```

The gateway applies the pilot line and the SPAs to each side's crew, turns on the fusion game options, and logs both
(`Pilot line:` and `Pilot SPAs:`).
