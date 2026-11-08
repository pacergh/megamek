// MegaMek spectator client - MegaMek unit icons, served at runtime by the gateway from the operator's own MegaMek
// data (never bundled). GPLv3 code, part of MegaMek; the art itself is CC BY-NC-SA 4.0 and must be shown with its
// attribution (see the gateway's /art/credits page and README.md).
//
// A unit's `icon` is a URL path on the gateway (UnitView.icon). Images load in the background; until one has loaded,
// or when it fails or the unit has no icon, the token keeps its glyph.

/** The licence the gateway's unit art is under (UnitArt.LICENSE). */
export const ART_LICENSE = "CC BY-NC-SA 4.0";
export const ART_LICENSE_URL = "https://creativecommons.org/licenses/by-nc-sa/4.0/";
/** The gateway's attribution page (UnitArt.CREDITS_PATH). */
export const ART_CREDITS_PATH = "/art/credits";

/** The gateway's HTTP origin for its WebSocket URL: ws://host:port/ws -> http://host:port. */
export function gatewayHttpBase(socketUrl: string): string {
  const url = new URL(socketUrl);
  url.protocol = url.protocol === "wss:" ? "https:" : "http:";
  return url.origin;
}

/** Something that can hand the board a loaded icon (or null: draw the glyph). */
export interface IconSource {
  image(path: string | null): CanvasImageSource | null;
}

type Loader = (url: string, done: () => void, failed: () => void) => CanvasImageSource;

/** The browser's image loader. */
const browserLoader: Loader = (url, done, failed) => {
  const img = new Image();
  img.decoding = "async";
  img.onload = done;
  img.onerror = failed;
  img.src = url;
  return img;
};

/** Loads each icon once; asks for a redraw when one arrives. */
export class IconCache implements IconSource {
  private readonly entries = new Map<string, { image: CanvasImageSource; state: "loading" | "ready" | "failed" }>();

  constructor(
    private readonly base: string,
    private readonly onLoad: () => void,
    private readonly load: Loader = browserLoader,
  ) {}

  image(path: string | null): CanvasImageSource | null {
    if (!path) return null;
    let entry = this.entries.get(path);
    if (!entry) {
      const created: { image: CanvasImageSource; state: "loading" | "ready" | "failed" } = {
        image: null as unknown as CanvasImageSource,
        state: "loading",
      };
      this.entries.set(path, created);
      created.image = this.load(
        this.base + path,
        () => {
          created.state = "ready";
          this.onLoad();
        },
        () => {
          created.state = "failed";
        },
      );
      entry = created;
    }
    return entry.state === "ready" ? entry.image : null;
  }

  /** Icons that failed to load (they keep the glyph). */
  failed(): string[] {
    return [...this.entries].filter(([, e]) => e.state === "failed").map(([path]) => path);
  }
}
