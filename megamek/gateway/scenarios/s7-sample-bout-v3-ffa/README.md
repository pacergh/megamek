# Sample Solaris VII free-for-all — `s7.scenario-input/3` (grand melee)

What the Solaris VII campaign manager's scenario generator writes for a four-entrant free-for-all under contract
`/3`: four one-unit sides (a–d), every faction on MMS team 0 ("no team", so everyone is everyone's enemy), deployed
round the compass (N, S, E, W). The manager pins byte-identical copies in its `tests/fixtures/s7-sample-bout-v3-ffa/`.

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout-v3-ffa/scenario.mms --bots --rounds 30 -port 2346"
```
