// MegaMek spectator client - entry point: layout, wiring and the frame pipeline. GPLv3, part of MegaMek.
//
//   socket (net.ts) -> playback queue (playback.ts) -> render(state) -> board + units + side panels
//
// Query parameters: ?step=ms (playback pacing, default 700, 0 = live), ?ws=url (gateway socket), ?demo (render the
// captured sample frame with no gateway).
import "./style.css";
import { BoardCanvas } from "./boardCanvas";
import { playerColour } from "./colours";
import { h } from "./dom";
import { LogPanel } from "./gameLog";
import { hexLabel } from "./hex";
import { Connection, resolveSocketUrl, type ConnectionStatus } from "./net";
import { Playback, stepFromQuery } from "./playback";
import { PlayersPanel } from "./playersPanel";
import type { StateFrame } from "./protocol";
import { describeTerrain } from "./terrain";
import { UnitLayer } from "./unitLayer";
import { UnitPanel } from "./unitPanel";

const params = new URLSearchParams(location.search);
const STEPS = [0, 200, 400, 700, 1000, 1500, 2500];

// ---------------------------------------------------------------------------------------------------------------
// Layout
// ---------------------------------------------------------------------------------------------------------------

const stat = (label: string, cls = "") => {
  const v = h("span", { class: "v" }, "–");
  return { el: h("span", { class: `stat ${cls}`.trim() }, h("span", { class: "k" }, label), v), v };
};
const phase = stat("Phase", "phase");
const round = stat("Round");
const active = stat("Acting");

const connEl = h("span", { class: "conn connecting", title: "" }, h("span", { class: "dot" }), h("span", { class: "label" }, "connecting…"));
const pauseBtn = h("button", { title: "Pause / resume playback (space)", "aria-pressed": "false" }, "❚❚");
const stepBtn = h("button", { title: "Show the next queued frame (→)" }, "▶|");
const liveBtn = h("button", { title: "Skip the backlog and jump to the newest frame (L)" }, "Live ⏭");
const speed = h(
  "select",
  { title: "Playback pace: at most one frame per…", "aria-label": "Playback pace" },
  ...STEPS.map((ms) => h("option", { value: ms }, ms === 0 ? "live" : `${ms} ms`)),
);
const queueEl = h("span", { class: "queue", title: "Frames waiting in the playback queue" }, "queue 0");
const resyncBtn = h("button", { class: "small", title: "Ask the gateway to re-send its latest snapshot" }, "Resync");

const header = h(
  "header",
  { class: "top" },
  h("span", { class: "brand" }, "MegaMek Spectator"),
  phase.el,
  round.el,
  active.el,
  h("span", { class: "spacer" }),
  h("span", { class: "playback" }, pauseBtn, stepBtn, speed, liveBtn, queueEl),
  resyncBtn,
  connEl,
);

const canvas = h("canvas", { "aria-label": "Game board" });
const info = h("span", { class: "info" }, "–");
const zoomIn = h("button", { class: "small", title: "Zoom in (+)" }, "+");
const zoomOut = h("button", { class: "small", title: "Zoom out (−)" }, "−");
const zoomFit = h("button", { class: "small", title: "Fit board (0, double-click)" }, "⤢");
const boardTitle = h("div", { class: "board-title" });
const empty = h("div", { class: "empty" }, "Waiting for the game state…");
const banner = h("div", { class: "banner", hidden: true });
const boardWrap = h(
  "div",
  { class: "board-wrap" },
  canvas,
  boardTitle,
  banner,
  empty,
  h("div", { class: "board-hud" }, h("div", { class: "zoom" }, zoomIn, zoomOut, zoomFit), info),
);
const side = h("aside", { class: "side" });
const toast = h("div", { class: "toast", role: "status" });
document.getElementById("app")!.append(header, h("main", {}, boardWrap, side), toast);

// ---------------------------------------------------------------------------------------------------------------
// Board, units, panels
// ---------------------------------------------------------------------------------------------------------------

let latest: StateFrame | null = null;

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

const unitPanel = new UnitPanel(select);
const playersPanel = new PlayersPanel();
const logPanel = new LogPanel();
side.append(playersPanel.section, unitPanel.detailSection, unitPanel.listSection, logPanel.section);

function select(id: number | null): void {
  unitPanel.select(id);
  units.setSelected(id);
  const unit = latest?.units.find((u) => u.id === id);
  board.setHighlight(unit?.pos ?? null);
  const at = id === null ? null : units.positionOf(id, performance.now());
  if (at) board.reveal(at);
}

// ---------------------------------------------------------------------------------------------------------------
// Rendering a state frame
// ---------------------------------------------------------------------------------------------------------------

function render(state: StateFrame): void {
  latest = state;
  phase.v.textContent = state.phase.replace(/_/g, " ");
  round.v.textContent = String(state.round);
  const acting = state.players.find((p) => p.id === state.activePlayerId);
  active.v.replaceChildren(
    ...(acting
      ? [h("span", { class: "swatch", style: `background:${playerColour(state.players, acting.id)}` }), acting.name]
      : [state.activePlayer ?? "–"]),
  );
  document.title = `${state.phase.replace(/_/g, " ")} · R${state.round} — MegaMek Spectator`;

  board.setBoard(state.board);
  const hasBoard = Boolean(state.board?.width);
  empty.hidden = hasBoard;
  if (!hasBoard) empty.textContent = state.phase === "lounge" ? "In the lobby — waiting for the next game…" : "No board in this game state.";
  banner.hidden = !(hasBoard && (state.phase === "lounge" || state.phase === "victory"));
  banner.textContent = state.phase === "victory" ? "Game over" : "Lobby — waiting for the next game";
  boardTitle.textContent = state.board
    ? `${state.board.name} · ${state.board.width}×${state.board.height}${state.board.boardCount > 1 ? ` · showing board 1 of ${state.board.boardCount}` : ""}`
    : "";

  units.tweenMs = tweenFor(playback.effectiveStep);
  units.update(state.units, state.players, state.board?.id ?? 0, state.activePlayerId, performance.now());
  unitPanel.update(state);
  playersPanel.update(state);
  logPanel.update(state);
  const selected = state.units.find((u) => u.id === unitPanel.selected);
  board.setHighlight(selected?.pos ?? null);
  framesShown++;
  updateQueue();
}

// ---------------------------------------------------------------------------------------------------------------
// Playback controls
// ---------------------------------------------------------------------------------------------------------------

let framesShown = 0;
let framesReceived = 0;
const playback = new Playback<StateFrame>(stepFromQuery(location.search), { show: render, changed: updateQueue });
playback.catchUp = params.get("catchup") !== "0";

function tweenFor(step: number): number {
  return step <= 0 ? 200 : Math.min(260, step * 0.8);
}
units.tweenMs = tweenFor(playback.step);

function updateQueue(): void {
  const catching = playback.effectiveStep < playback.step;
  queueEl.textContent = `queue ${playback.length}${catching ? " ⏩" : ""}`;
  queueEl.title = `Frames waiting: ${playback.length}. Received ${framesReceived}, shown ${framesShown}${
    playback.droppedFrames ? `, dropped ${playback.droppedFrames} (queue cap)` : ""
  }.${catching ? ` Catching up: ${Math.round(playback.effectiveStep)} ms per frame (?catchup=0 disables).` : ""}`;
  pauseBtn.setAttribute("aria-pressed", String(playback.paused));
  pauseBtn.textContent = playback.paused ? "▶" : "❚❚";
  stepBtn.disabled = playback.length === 0;
  liveBtn.disabled = playback.length === 0;
}

function setStep(ms: number): void {
  playback.setStep(ms);
  units.tweenMs = tweenFor(ms);
  if (![...speed.options].some((o) => Number(o.value) === ms)) speed.append(h("option", { value: ms }, `${ms} ms`));
  speed.value = String(ms);
  const url = new URL(location.href);
  url.searchParams.set("step", String(ms));
  history.replaceState(null, "", url);
}

if (![...speed.options].some((o) => Number(o.value) === playback.step)) {
  speed.append(h("option", { value: playback.step }, `${playback.step} ms`));
}
speed.value = String(playback.step);
speed.addEventListener("change", () => setStep(Number(speed.value)));
pauseBtn.addEventListener("click", () => playback.setPaused(!playback.paused));
stepBtn.addEventListener("click", () => playback.next());
liveBtn.addEventListener("click", () => playback.flush());

zoomIn.addEventListener("click", () => board.zoomBy(1.25));
zoomOut.addEventListener("click", () => board.zoomBy(0.8));
zoomFit.addEventListener("click", () => board.fit());

window.addEventListener("keydown", (e) => {
  if (e.target instanceof HTMLInputElement || e.target instanceof HTMLSelectElement || e.metaKey || e.ctrlKey) return;
  if (e.key === "+" || e.key === "=") board.zoomBy(1.25);
  else if (e.key === "-") board.zoomBy(0.8);
  else if (e.key === "0") board.fit();
  else if (e.key === "Escape") select(null);
  else if (e.key === " ") {
    e.preventDefault();
    playback.setPaused(!playback.paused);
  } else if (e.key === "ArrowRight") playback.next();
  else if (e.key === "l" || e.key === "L") playback.flush();
});

let toastTimer: ReturnType<typeof setTimeout> | undefined;
function showToast(text: string): void {
  toast.textContent = text;
  toast.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("show"), 5000);
}

function setConnection(status: ConnectionStatus, label: string, title = ""): void {
  connEl.className = `conn ${status}`;
  connEl.querySelector(".label")!.textContent = label;
  if (title) connEl.title = title;
}

// ---------------------------------------------------------------------------------------------------------------
// Data source
// ---------------------------------------------------------------------------------------------------------------

let serverInfo = "";
if (params.has("demo")) {
  // Offline: render the captured sample frame (docs/sample-state-frame.json) without a gateway.
  setConnection("open", "demo (sample frame)");
  resyncBtn.disabled = true;
  import("../../docs/sample-state-frame.json").then((m) => playback.push(m.default as unknown as StateFrame));
} else {
  const url = resolveSocketUrl(location, import.meta.env.DEV);
  const connection = new Connection(
    url,
    {
      status(s, detail) {
        if (s === "open") setConnection(s, "live", `${url}${serverInfo ? `\n${serverInfo}` : ""}`);
        else if (s === "connecting") setConnection(s, "connecting…", url);
        else setConnection(s, "offline", detail);
        resyncBtn.disabled = s !== "open";
      },
      hello(f) {
        serverInfo = `${f.server} · ${f.protocol} · spectator #${f.spectatorId}${f.gameAttached ? "" : " · no game attached yet"}`;
        connEl.title = `${url}\n${serverInfo}`;
      },
      state(f) {
        framesReceived++;
        playback.push(f);
      },
      error(f) {
        console.warn(`gateway error ${f.code}: ${f.message}`);
        showToast(`Gateway: ${f.message} (${f.code})`);
      },
      latency(ms) {
        setConnection("open", `live · ${Math.round(ms)} ms`, `${url}\n${serverInfo}`);
      },
    },
    import.meta.env.DEV,
  );
  resyncBtn.addEventListener("click", () => connection.resync());
  connection.start();
}
updateQueue();
