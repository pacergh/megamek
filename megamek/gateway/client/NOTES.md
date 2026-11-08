# Spectator client — decision notes

Short log of the decisions behind `megamek/gateway/client/` (branch `feature/spectator-client`).

## Toolchain
- Vite 8 + TypeScript 7 (the native `tsc`) + Vitest 5, no UI framework: the client is one canvas plus a few DOM
  panels, so plain TS modules keep the bundle tiny and the frame loop obvious.
- `npm run build` = `tsc --noEmit` + `vitest run` + `vite build`, so a contract or geometry regression fails the build.
- `base: "./"` — relative asset URLs, so `dist/` works wherever the gateway mounts it.

## M1 — typed contract
- **Hand-written types** (`src/protocol.ts`) rather than generated ones: the Java records don't say which reference
  fields are really nullable, and hand-written types can say `activePlayerId?` / `pos: Position | null` precisely.
- Each interface has a runtime descriptor (`RECORDS`, `FRAMES`) checked with `satisfies Record<keyof T, ...>`, so the
  compiler rejects a descriptor that is missing or adds a key.
- `test/contract.test.ts` parses the Java sources and fails on drift:
  `ViewModel.java` (names, order, basic types, NON_NULL→`?` vs ALWAYS→`|null`), the Java wire-contract test's
  `Set.of(...)` assertions, `Frames.java` hello/error/pong fields, `PROTOCOL` and `SCHEMA_VERSION`, and validates
  `docs/sample-state-frame.json`. Verified by mutating `ViewModel.java` and `ViewModelBuilderTest.java` — both fail.
- Dev builds also validate the first live `state` frame and `console.warn` any drift (warn, not error).
- Socket URL: `?ws=` overrides; the Vite dev server defaults to `ws://localhost:8080/ws`; a build served by the gateway
  uses its own origin's `/ws`. Reconnect with exponential backoff (0.5 s → 10 s), `ping` every 10 s for latency.
