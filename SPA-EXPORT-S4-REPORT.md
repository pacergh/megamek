# SPA export — S4: the gateway applies SPAs

**Repo:** fork · **Branch:** `feature/spa-export`

## What landed
- **`S7PilotSpas`** (new). At scenario load, right after `S7PilotLine`, for a `/2` bout:
  - turns on the integration module's recommended set: `pilot_advantages`, `edge`, `toughness`,
    `rpg_gunnery`, `artillery_skill`, `individual_initiative`, `command_init` (fatigue, PSR fumbles
    and implants stay off);
  - sets each crew's artillery skill to its pilot-line gunnery (the RPG gunnery numbers already are),
    so the separate artillery skill changes nothing by itself;
  - applies each pilot's `spas` to the crew's options: on/off abilities on at any level, choice
    abilities take their `choice`, number-valued ones their `level`;
  - applies **only** the engine's pilot special abilities (the `lvl3Advantages` group), so an SPA list
    can never touch Edge (the pilot line's), implants or anything else; an unknown id, one outside
    that group, or a choice ability without a choice is skipped with a warning, never failing the bout.
  - A `/1` bout is untouched: no SPAs, no extra options — it runs exactly as before.
- **`GatewayMain.prepareGame`** logs `Pilot SPAs:` lines beside the existing `Pilot line:` ones.

## Tests
- `S7PilotSpasTest` (5): the `/2` sample's SPAs land on the right crews and the engine answers with
  them (Kai's medium/long range modifiers 1/2 with Sniper vs Dex's 2; Human TRO `Mek`; Dex's Melee
  Specialist +1 physical damage); the options are on and the pilot line under them is unchanged;
  a `/1` bout is untouched; unknown ids, `edge` and an implant id are skipped (Edge stays the pilot
  line's); a choice SPA without a choice is skipped.
- `S7SpaLiveTest` (1): a **real bout** on a real server — the manager's `/2` sample, Princess on both
  sides, 8 rounds, result signed and posted — then the engine's own to-hit breakdowns from the
  "needs N" reports: every Kai shot at medium/long range carries a halved modifier, every Dex shot the
  standard one. Five consecutive runs passed. Kept at `megamek/build/gateway-s7-spa/`.

## The live-bout confirmation
**1. Gateway CLI, manager-generated scenario** (`runGateway --scenario …/s7-sample-bout-v2/scenario.mms --bots --rounds 8`):

```
Pilot line: side A unit 101 (Kai Vance): edge 2, toughness 1, initiative +1, wound penalty +1; gunnery 4, piloting 5
Pilot line: side B unit 201 (Dex Orlov): edge 1, toughness -1, initiative -1, wound penalty +2; gunnery 6, piloting 7
Pilot SPAs: game options pilot_advantages, edge, toughness, rpg_gunnery, artillery_skill, individual_initiative, command_init
Pilot SPAs: side A unit 101 (Kai Vance): atow_combat_sense, eagle_eyes, hot_dog, human_tro=Mek, sniper
Pilot SPAs: side B unit 201 (Dex Orlov): melee_master, melee_specialist
Game turn limit: 8 rounds
Bout cmsample0bout0000000002 over after 8 rounds: winner draw (timeout)
```

**2. Sniper in the engine's to-hit numbers** (`S7SpaLiveTest`, one run, same bout):

```
round 3, Kai (Sniper), medium: 4 (gunnery (L) skill) + 3 (attacker jumped) + 1 (medium range)
round 4, Dex,          medium: 6 (gunnery (L) skill) + 1 (attacker walked) + 2 (medium range) + 1 (target in light woods)
round 4, Kai (Sniper), medium: 4 (gunnery (M) skill) + 1 (target moved 3-4 hexes) + 1 (medium range)
```
Medium range is +2 in BattleTech; Sniper halves it to +1 for Kai only. The "gunnery (L)/(M)" lines are
RPG gunnery in effect (all three numbers = the bridge's Gunnery).

**3. Manager → gateway, end to end** (the manager's services and local orchestrator; the seed's Kai
Vance, a MechWarrior 6 Duelist read from Postgres, vs the Gladiator premade Tomas Vex, training bout):

```
contract s7.scenario-input/2
side a Kai Vance spas [{"id":"blood_stalker","level":1,"choice":null}]
side b Tomas Vex spas [{"id":"melee_master","level":1,"choice":null},{"id":"melee_specialist","level":1,"choice":null}]
Pilot SPAs: side A unit 101 (Kai Vance): blood_stalker
Pilot SPAs: side B unit 201 (Tomas Vex): melee_master, melee_specialist
Bout … over after 11 rounds: winner b (destroyed)
Kick (Left leg) at Wolverine WVR-6R (Kai Vance); needs 6, rolls 8 … takes 12 damage to LL.
Kick (Left leg) at Wolverine WVR-6R (Kai Vance); needs 1, rolls 6 … takes 12 damage to HD.
Punch (Left Arm) at Shadow Hawk SHD-2H (Tomas Vex); needs 7, rolls 10 … takes 6 damage to RA.
ingested: Training: Tomas Vex beat Kai Vance (destroyed, 11 rounds). … nothing applied.
```
A 55-ton 'Mech kicks for 11: Tomas's 12 is Melee Specialist's +1; Kai's punch (no SPA) is the plain 6.
The training bout was created in the seed campaign (`@seed.example.test`) and is now completed.
A stray MegaMek server from an earlier session still holds ports 2380/8380 (PID 32447, started
17:03); it was left running and this run used 2390.

## Gates
Fork `:megamek:gatewayTest` ✓ (100, cross-play included). Server dist rebuilt
(`gatewayServerDist -PgatewayBuildClient -PgatewayAllUnits`). The manager is untouched in S4.
