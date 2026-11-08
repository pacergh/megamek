# Integration I3 — MegaMek unit art in the web client, non-commercial (2026-11-08)

Branch `feature/integration` (fork). Protocol bumped to **`mm-spectator/0.6`**.

## Decision

The Solaris VII platform is non-commercial (stated by the user for this roadmap), which satisfies the NC clause of
the art's **CC BY-NC-SA 4.0** licence (`LICENSE.assets`; the top-level `LICENSE` prose says CC-BY-NC in one place, so
the stricter NC-SA terms are what this follows). The C6 "glyphs only" hold is lifted, under these conditions.

## What changed

- **Served at runtime, never bundled.** `UnitArt` loads the operator's `images/units` directory: `--unit-art DIR`,
  else env `MEGAMEK_UNIT_ART_DIR`, else the engine's own `data/images/units` when present (source runs);
  `--no-unit-art` turns it off. The slim server dist has no images, so there it needs one of the first two. The client
  build and the jar contain no art.
- **Same icon as the Java client.** The lookup is the engine's own `MekTileset` with `mekset.txt` (exact name →
  chassis → type/weight default). Embedded-icon custom units get none.
- **Safe serving.** `GET /art/units/<path>` serves only files a lookup resolved to, inside the art directory (real
  paths checked; `..` and symlink escapes refused); 404 otherwise or when art is off. Cached for a day.
- **Wire (0.6):** `UnitView.icon` = the URL path or null; `hello.unitArt` = icons on. Java records, the Java contract
  test, `protocol.ts`, the sample frame and the TS contract test all updated together.
- **Client:** `unitArt.ts` loads each icon once (redraw on load); the token multiplies the greyscale icon over the
  owner-coloured disc (MegaMek's subtractive tint), clipped and upright, facing wedge unchanged. **Fallback**: the
  glyph whenever there is no icon, it has not loaded yet, or it failed. The gateway's HTTP origin is derived from the
  socket URL, so `?ws=` against another gateway still finds its icons.
- **Attribution (BY + SA):** whenever `hello.unitArt` is true the board shows, top right: "Unit art: MegaMek project
  artists · CC BY-NC-SA 4.0 (linked) · non-commercial · credits". `/art/credits` (gateway) lists the artists from
  `mekset.txt`'s credits (e-mail addresses dropped: names, not addresses), the licence and link, "non-commercial",
  the ShareAlike term, the source (mm-data), the changes (scaled, tinted as MegaMek displays them, otherwise
  unmodified), no-warranty, and the trademark notice.
- **Recorded in:** `megamek/gateway/client/README.md` (new: the art and licence section), a delimited note appended
  after the licence text in `LICENSE.assets`, the gateway README (options + protocol), and `client/NOTES.md`.

## Checked live

`runGateway` with the close-duel scenario: the Rifleman and Marauder tokens show their MegaMek icons tinted red and
green, the attribution line sits clear of the zoom HUD, and `/art/credits` renders the full notice (screenshots taken
in the in-app browser). The same run with the sample campaign bout played 13 rounds to a decisive result (I2's
`bout-result.json`: A wins, `destroyed`; B's Shadow Hawk wrecked at 16/91 structure, A's Wolverine damaged).

## Tests (green)

- Gateway: `UnitArtTest` (6): mekset rules give `meks/Wolverine.png` / `meks/Shadowhawk.png` for the sample bout;
  only resolved files are served; credits read without e-mails; the view model carries `icon` only with art on; a
  `../` entry and a missing file give no icon; the directory precedence; the HTTP routes (image bytes and type, 404
  for unresolved and encoded-traversal paths, the credits page's licence/NC/SA text, 404 when off); `hello.unitArt`.
  `ViewModelBuilderTest` asserts the new `icon` field. Full suite: 61 tests.
- Client: 118 tests (new `unitArt.test.ts`: HTTP origin from the socket URL; glyph until loaded, then the icon; no
  icon / failed icon stay glyphs; one load per icon) + build, including the Java↔TS contract check.
- Also fixed a **pre-existing flaky test**: `CrossPlayTest` ended stalemates with a `/victory` chat command, which
  the engine only honours once the other side answers `/defeat` (a browser seat never does): one run went to round
  190 and timed out. It now uses the engine's game turn limit (20 rounds → draw), the same mechanism as I1.
