// MegaMek web client - the tiny markup the guidance and help copy is written in. GPLv3, part of MegaMek.
//
//   [Enter]   a key cap
//   **Done**  bold (a button or a name)
//   {player}  filled in from the state; the value is plain text, never read as markup
//
// Parsing is pure (segments), so the copy can be tested as text; toNodes turns segments into DOM.
import { h } from "../dom";

export interface Segment {
  kind: "text" | "key" | "strong";
  text: string;
}

export type Vars = Readonly<Record<string, string | number>>;

const TOKEN = /(\[[^\]]+\]|\*\*[^*]+\*\*)/;

/** Splits a template into segments and fills in {vars} (an unknown var stays as written, so a gap is visible). */
export function parse(template: string, vars: Vars = {}): Segment[] {
  const fill = (s: string) => s.replace(/\{(\w+)\}/g, (all, name: string) => (name in vars ? String(vars[name]) : all));
  const out: Segment[] = [];
  for (const part of template.split(TOKEN)) {
    if (!part) continue;
    if (part.startsWith("[") && part.endsWith("]")) out.push({ kind: "key", text: fill(part.slice(1, -1)) });
    else if (part.startsWith("**") && part.endsWith("**") && part.length > 4) out.push({ kind: "strong", text: fill(part.slice(2, -2)) });
    else out.push({ kind: "text", text: fill(part) });
  }
  return out;
}

/** The segments as plain text (key caps by their label), e.g. for tests and accessible names. */
export function plain(segments: readonly Segment[]): string {
  return segments.map((s) => s.text).join("");
}

export function toNodes(segments: readonly Segment[]): Node[] {
  return segments.map((s) => (s.kind === "key" ? h("kbd", {}, s.text) : s.kind === "strong" ? h("strong", {}, s.text) : document.createTextNode(s.text)));
}
