// MegaMek spectator client - entry point. GPLv3, part of MegaMek.
import "./style.css";
import { BoardCanvas } from "./boardCanvas";
import { h } from "./dom";
import { hexLabel } from "./hex";
import { Connection, resolveSocketUrl, type ConnectionStatus } from "./net";
import type { StateFrame } from "./protocol";
import { describeTerrain } from "./terrain";
import { UnitLayer } from "./unitLayer";
import { UnitPanel } from "./unitPanel";

const params = new URLSearchParams(location.search);

const connEl = h("span", { class: "conn connecting" }, h("span", { class: "dot" }), h("span", { class: "label" }, "connecting…"));
const phaseEl = h("span", { class: "v" }, "–");
const roundEl = h("span", { class: "v" }, "–");
const header = h(
  "header",
  { class: "top" },
  h("span", { class: "brand" }, "MegaMek Spectator"),
  h("span", { class: "stat phase" }, h("span", { class: "k" }, "Phase"), phaseEl),
  h("span", { class: "stat" }, h("span", { class: "k" }, "Round"), roundEl),
  h("span", { class: "spacer" }),
  connEl,
);

const canvas = h("canvas", { "aria-label": "Game board" });
const info = h("span", { class: "info" }, "–");
const zoomIn = h("button", { class: "small", title: "Zoom in (+)" }, "+");
const zoomOut = h("button", { class: "small", title: "Zoom out (−)" }, "−");
const zoomFit = h("button", { class: "small", title: "Fit board (0, double-click)" }, "⤢");
const boardTitle = h("div", { class: "board-title" });
const empty = h("div", { class: "empty" }, "Waiting for the game state…");
const boardWrap = h(
  "div",
  { class: "board-wrap" },
  canvas,
  boardTitle,
  empty,
  h("div", { class: "board-hud" }, h("div", { class: "zoom" }, zoomIn, zoomOut, zoomFit), info),
);

const side = h("aside", { class: "side" });
document.getElementById("app")!.append(header, h("main", {}, boardWrap, side));

let latest: StateFrame | null = null;

function select(id: number | null): void {
  unitPanel.select(id);
  units.setSelected(id);
  const unit = latest?.units.find((u) => u.id === id);
  board.setHighlight(unit?.pos ?? null);
  const at = id === null ? null : units.positionOf(id, performance.now());
  if (at) board.reveal(at);
}

const unitPanel = new UnitPanel(select);
side.append(unitPanel.detailSection, unitPanel.listSection);

const board = new BoardCanvas(canvas, {
  hover(hex) {
    const data = hex ? board.hexData(hex.x, hex.y) : undefined;
    const here = hex ? units.unitsInHex(hex.x, hex.y).map((u) => u.name) : [];
    info.textContent =
      data && hex
        ? `${hexLabel(hex.x, hex.y)}  (${hex.x},${hex.y})  level ${data.elevation}  ${describeTerrain(data)}${here.length ? "  ·  " + here.join(", ") : ""}`
        : "–";
  },
  click(hex, at) {
    const unit = units.unitAt(at, performance.now()) ?? (hex ? units.unitsInHex(hex.x, hex.y)[0] : undefined);
    select(unit ? unit.id : null);
  },
});
const units = new UnitLayer(() => board.requestDraw());
board.addLayer(units);
zoomIn.addEventListener("click", () => board.zoomBy(1.25));
zoomOut.addEventListener("click", () => board.zoomBy(0.8));
zoomFit.addEventListener("click", () => board.fit());
window.addEventListener("keydown", (e) => {
  if (e.target instanceof HTMLInputElement || e.target instanceof HTMLSelectElement) return;
  if (e.key === "+" || e.key === "=") board.zoomBy(1.25);
  else if (e.key === "-") board.zoomBy(0.8);
  else if (e.key === "0") board.fit();
  else if (e.key === "Escape") select(null);
});

function render(state: StateFrame): void {
  phaseEl.textContent = state.phase.replace(/_/g, " ");
  roundEl.textContent = String(state.round);
  latest = state;
  board.setBoard(state.board);
  units.update(state.units, state.players, state.board?.id ?? 0, state.activePlayerId, performance.now());
  unitPanel.update(state);
  const selected = state.units.find((u) => u.id === unitPanel.selected);
  board.setHighlight(selected?.pos ?? null);
  empty.hidden = Boolean(state.board?.width);
  boardTitle.textContent = state.board ? `${state.board.name} · ${state.board.width}×${state.board.height}` : "";
}

function setConnection(status: ConnectionStatus, label: string): void {
  connEl.className = `conn ${status}`;
  connEl.querySelector(".label")!.textContent = label;
}

if (params.has("demo")) {
  // Offline: render the captured sample frame (docs/sample-state-frame.json) without a gateway.
  setConnection("open", "demo (sample frame)");
  import("../../docs/sample-state-frame.json").then((m) => render(m.default as unknown as StateFrame));
} else {
  const url = resolveSocketUrl(location, import.meta.env.DEV);
  new Connection(
    url,
    {
      status: (s, detail) => setConnection(s, s === "open" ? "live" : s === "connecting" ? "connecting…" : detail),
      hello: (f) => console.info(`hello: ${f.protocol} from ${f.server}, spectator #${f.spectatorId}`),
      state: render,
      error: (f) => console.warn(`gateway error ${f.code}: ${f.message}`),
      latency: () => {},
    },
    import.meta.env.DEV,
  ).start();
}
