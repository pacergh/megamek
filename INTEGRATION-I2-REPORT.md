# Integration I2 — the gateway emits and POSTs `s7.bout-result/1` (2026-11-08)

Branch `feature/integration` (fork). The manager is untouched; its verifier was run over the gateway's real output.

## Confirmed against the manager's code

| Item | Actual value |
|---|---|
| Endpoint | `POST /api/gateway/bout-results` (`src/app/api/gateway/bout-results/route.ts`); 503 when the manager has no secret, 413 > 256 KB, 401 bad signature, 404 no running game for the bout, 422 rejected, 200 `{ok, summary}` |
| Signature | header `X-S7-Signature`, value `sha256=<hex HMAC-SHA256(raw body, MEGAMEK_GATEWAY_SECRET)>`, compared in constant time over the exact text (`ingest.ts`) |
| Contract | `contract, boutId, gameId?, endedAt (ISO with offset), rounds, outcome{winner a/b/draw, reason destroyed/ejected/surrender/forfeit/timeout/other}, units[2]{side, externalId, state intact/damaged/destroyed, armorRemaining?, armorMax?, internalRemaining?, internalMax?, pilot{hits 0-6, dead, ejected?}}, salvage?, log? (≤ 500)` (`contracts.ts`) |
| Mapping on ingest | wounds taken = final hits − starting hits (dead = 6); 'Mech damage = `state`, or "damaged" if an intact unit lost armor/structure; unit ids must be 101 / 201 |

## What the gateway does

- `S7Bout` listens to the server's game; the **first time the engine enters the victory phase** it builds the
  document there (on the thread changing the game, so the read is consistent). The engine alone decides the bout is
  over.
- `S7BoutResult` maps the end state:
  - **winner**: the engine's victory player, or team, mapped to the side owning that unit; otherwise a draw.
  - **reason**: draw + expired game turn limit → `timeout`; loser ejected → `ejected`; loser destroyed / crew killed →
    `destroyed`; loser fled, pushed out or captured → `surrender`; never joined → `forfeit`; `/victory` + `/defeat` →
    `surrender`; anything else → `other`.
  - **units**: the spectator view model's `UnitView` (armor/internal remaining and max, destroyed, doomed, removed,
    pilot hits/dead) plus `Crew.isEjected()`. **state**: `destroyed` only when the machine is lost (center torso
    structure or engine gone, or devastated; other unit types follow the engine's flag). A 'Mek the engine counts as
    destroyed only because its pilot **died or ejected** is reported `damaged`/`intact` by its armor and structure, so
    the manager repairs it instead of scrapping it. Pilot hits are clamped 0–6; dead → 6.
  - **log**: the whole game's reports as plain text, last 200 lines. **salvage** is omitted (the GM's call).
- `S7ResultReporter` always writes `bout-result.json` beside the scenario-input document, then POSTs it when
  `MEGAMEK_RESULTS_URL` (or `--results-url`) and `MEGAMEK_GATEWAY_SECRET` are set **in the server process's
  environment** (the manager's orchestrator spawns the server with its own environment, so setting both in the
  manager's `.env` is enough). The secret is never a command-line argument. Retries on network errors / 5xx / 408 /
  429 (2 s, 5 s, 15 s, 30 s, 60 s); any other 4xx is final and logged. A daemon thread, so it never holds the game
  or the JVM.
- Dist: `megamek-server.sh` launcher (runs the jar from the dist directory, absolutising `--scenario` /
  `--scenario-input` first), because the orchestrator starts the command with cwd = the bout's work dir and the
  engine resolves `data/`, `mmconf/`, `logs/` from its cwd.

## Tests (all green: 55 gateway tests; client 115 tests + build unchanged)

- `S7BoutResultTest` (7): A destroys B; B ejects (B's 'Mek "damaged", reason `ejected`); A's pilot killed (dead, 6
  hits, 'Mek damaged, reason `destroyed`); turn-limit draw → `timeout`; fleeing → `surrender`; winner by player id;
  exact JSON key order and no `salvage`.
- `S7ResultReporterTest` (6): HMAC known vector and UTF-8 handling; a **mock results endpoint that verifies the
  signature like the manager** (401 if wrong): signed POST accepted, body/content type/file checked; 503, 503, 200 is
  retried to success; 422 is not retried; a wrong secret is refused; unreachable endpoint gives up; env
  configuration (no URL → file only; URL without secret → never posts unsigned; `--results-url` wins).
- `S7BoutLiveTest` (1): a **real dedicated server** loads the sample bout through the sidecar, the pilot line is on
  the server's game before anyone connects, Princess plays both sides under a 2-round turn limit, and the signed
  document arrives at the mock endpoint (draw / `timeout`, units 101 and 201 with real armor maxima, 100+ log lines,
  same bytes on disk). The received body and header are kept in `megamek/build/gateway-s7/`.

### Cross-check with the manager's own verifier (run in the manager repo, no code copied either way)

A throwaway script imported the manager's `verifySignature`, `parseBoutResult` and `resultFromContract` and ran them
over the exact bytes and header the live test received:

```
signature accepted: true
tampered body rejected: true
parsed: s7.bout-result/1 cmsample0bout0000000001 { winner: 'draw', reason: 'timeout' } rounds 2 log 103 lines
result input: {"winner":"draw","fighterAWounds":0,"fighterBWounds":0,"mechADamage":"none","mechBDamage":"none",...}
```

## Notes

- When the manager accepts a result it stops the bout's server (SIGTERM) before it answers, so the gateway usually
  sees its POST cut off rather than the 200. That is expected; the manager has recorded the result by then.
- The live test's 2-round limit makes it a timeout draw; a decisive bout is exercised in I5.
