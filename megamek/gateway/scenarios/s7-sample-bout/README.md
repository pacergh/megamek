# Sample Solaris VII campaign bout

What the Solaris VII campaign manager's local orchestrator writes for a bout: the generated `scenario.mms` and, beside
it, the `s7.scenario-input/1` document `scenario-input.json` carrying the full pilot line. Both were produced by the
manager's own scenario generator (this directory holds only its output, no manager code). The gateway tests use them
as the contract fixture.

Play it with Princess on both sides (from the slim dist: `./megamek-server.sh ...`; from source: `runGateway`):

```bash
./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/s7-sample-bout/scenario.mms --bots --rounds 30 -port 2346"
```

The gateway picks up `scenario-input.json` beside the scenario, applies edge / toughness / initiative / wound
penalty, and at game end writes `bout-result.json` (the `s7.bout-result/1` document) next to it, POSTing it to
`MEGAMEK_RESULTS_URL` when that and `MEGAMEK_GATEWAY_SECRET` are set.
