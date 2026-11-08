// MegaMek web client - the way back to the page that opened the game. GPLv3, part of MegaMek.
//
// A campaign manager (or any launcher) opens the client as http://host:port/?return=<its page>&returnName=<its name>.
// The client then offers that page as a link: the player can leave the game (conceding or not) and go back. Only
// http(s) URLs are accepted, so the parameter can't turn the link into a script; the name is shown as plain text.

/** The `return` parameter as a safe http(s) URL, or null. */
export function returnUrl(search: string): string | null {
  const raw = new URLSearchParams(search).get("return");
  if (!raw) return null;
  try {
    const url = new URL(raw);
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}

/** The link text: "← Back to <returnName>", or to the URL's host when the launcher gave no name. */
export function returnLabel(search: string, url: string): string {
  const name = new URLSearchParams(search).get("returnName")?.trim().slice(0, 60);
  return `← Back to ${name || new URL(url).host}`;
}
