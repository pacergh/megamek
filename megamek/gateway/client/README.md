# MegaMek web client

The HTML5 spectator and player client for the MegaMek web gateway (Vite + TypeScript, no framework). How to build,
run and develop it is in [../README.md](../README.md#spectator-client-client); the design log is
[NOTES.md](NOTES.md). The code is GPLv3, part of MegaMek.

## Unit art and its license

The board shows MegaMek's own unit icons when the gateway has them, and glyph tokens otherwise.

- **Not bundled.** Neither this client's build nor the gateway jar nor the slim server distribution contains any unit
  art. The gateway reads it at runtime from the operator's copy of the MegaMek data (mm-data's `images/units`):
  `--unit-art DIR`, else the environment variable `MEGAMEK_UNIT_ART_DIR`, else the engine's own `data/images/units`
  when it exists (source runs); `--no-unit-art` turns it off. The icon for each unit is chosen with the engine's
  `mekset.txt` rules (exact name, chassis, then the type/weight default), exactly as in the Java client, and the
  gateway serves only files that lookup resolved to, at `/art/units/...`.
- **License.** The art is MegaMek's, licensed **CC BY-NC-SA 4.0** (`LICENSE.assets` at the repository root).
  - **NC:** it may only be used non-commercially. The Solaris VII platform this fork serves is a non-commercial fan
    project, which is what allows the icons to be shown at all; a commercial deployment must turn them off.
  - **BY:** whenever icons are on (the `hello` frame's `unitArt`), the client shows a visible attribution on the
    board: "Unit art: MegaMek project artists · CC BY-NC-SA 4.0 (linked to the license) · non-commercial · credits".
    The **credits** page (`/art/credits`, served by the gateway) names the artists as MegaMek's `mekset.txt` credits
    them (e-mail addresses dropped), the license with its link, the source (mm-data), the no-warranty note, the
    trademark notice, and the changes.
  - **Changes:** icons are scaled to the token size and tinted with the owning player's colour (the same subtractive
    tint the Java client applies); they are not otherwise modified.
  - **SA:** the credits page states that adaptations must be shared under the same license. This client makes none
    beyond the display transform above.
- **Fallback.** A unit with no icon file (custom units with embedded icons, a missing or unreadable file), an icon
  that fails to load, or a gateway without art gets the glyph token, so the board never depends on the art.

Wire: `UnitView.icon` (a URL path on the gateway, or null) and `HelloFrame.unitArt`, protocol `mm-spectator/0.6`.
