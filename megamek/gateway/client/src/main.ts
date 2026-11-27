// MegaMek spectator client - entry point: layout, wiring and the frame pipeline. GPLv3, part of MegaMek.
//
//   socket (net.ts) -> playback queue (playback.ts) -> render(state) -> board + units + attacks + side panels
//                   \-> board frames, kept by revision; each state names the revision of its map
//
// Query parameters: ?step=ms (playback pacing, default 700, 0 = live), ?ws=url (gateway socket), ?demo (render the
// captured sample frame with no gateway), ?seat=<player>&token=<join token> (a bout's join link), ?watch=<token> (its
// watch link).
import "./style.css";
import { AttackLayer } from "./attackLayer";
import { BoardCanvas } from "./boardCanvas";
import { playerColour } from "./colours";
import { h, replace } from "./dom";
import { LogPanel } from "./gameLog";
import { hexCenter, hexLabel } from "./hex";
import { Connection, resolveSocketUrl, type ConnectionStatus } from "./net";
import { Playback, stepFromQuery } from "./playback";
import { PlayersPanel } from "./playersPanel";
import { PlayController } from "./play/controller";
import { ACTING_MODES, TURN_PHASES } from "./play/orders";
import { OverlayLayer } from "./play/overlayLayer";
import { Requests } from "./play/requests";
import { SeatPanel, openSeats, type Seat } from "./seatPanel";
import type { BoardFrame, BoardView, StateFrame, UnitView } from "./protocol";
import { describeTerrain } from "./terrain";
import { ART_CREDITS_PATH, ART_LICENSE, ART_LICENSE_URL, IconCache, gatewayHttpBase } from "./unitArt";
import { UnitLayer } from "./unitLayer";
import { MineLayer, describeMines } from "./mineLayer";
import { UnitPanel } from "./unitPanel";
import { locationReadout } from "./readout/locations";
import { initiativeSummary } from "./readout/turns";
import { combatReadout, initiativeRows } from "./readout/combat";
import { collapsible } from "./readout/collapsible";
import { AlertFeed, alertCard, eventStyle } from "./readout/alerts";
import { KnownPlayers, victoryText } from "./victory";
import { ReplayBuffer } from "./history";
import { returnLabel, returnUrl } from "./returnLink";
import { actionStates, type ActionState } from "./guide/actions";
import { COACH_TEXT, CoachMarks, autoShowTour, localStore, type CoachMark } from "./guide/coachMarks";
import { keyAction, type KeyAction } from "./guide/controls";
import { guidanceFor } from "./guide/guidance";
import { HelpPanel } from "./guide/helpPanel";
import { GuideStrip } from "./guide/strip";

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
const scrubber = h("input", {
  type: "range",
  min: 0,
  max: 0,
  value: 0,
  class: "scrubber",
  title: "Replay: drag back through this game (← / → step, L back to live)",
  "aria-label": "Replay position",
}) as HTMLInputElement;
const resyncBtn = h("button", { class: "small", title: "Ask the gateway to re-send its latest snapshot" }, "Resync");

const brand = h("span", { class: "brand" }, "MegaMek Spectator");
// The page that opened this game (?return=…), e.g. the campaign manager's bout page.
const back = returnUrl(location.search);
const backText = back ? returnLabel(location.search, back) : "";
const backLink = () =>
  back ? h("a", { class: "return-link", href: back, title: "Leave the game page (your seat is kept for a while)" }, backText) : null;
const header = h(
  "header",
  { class: "top" },
  brand,
  phase.el,
  round.el,
  active.el,
  h("span", { class: "spacer" }),
  backLink(),
  h("span", { class: "seat-slot" }),
  h("span", { class: "playback" }, pauseBtn, stepBtn, speed, liveBtn, queueEl, scrubber),
  resyncBtn,
  connEl,
);

const canvas = h("canvas", { "aria-label": "Game board" });
const info = h("span", { class: "info" }, "–");
const zoomIn = h("button", { class: "small", title: "Zoom in (+)" }, "+");
const zoomOut = h("button", { class: "small", title: "Zoom out (−)" }, "−");
const zoomFit = h("button", { class: "small", title: "Fit board (0, double-click)" }, "⤢");
const fireBtn = h("button", { class: "small", title: "Show fire lines and hit flashes (F)", "aria-pressed": "true" }, "Fire");
const boardTitle = h("div", { class: "board-title" });
const boardTabs = h("div", { class: "board-tabs", hidden: true });
const empty = h("div", { class: "empty" }, "Waiting for the game state…");
const banner = h("div", { class: "banner", hidden: true });
// Hovering a unit on the board shows its damage by location without selecting it.
const hoverCard = h("div", { class: "hover-card", hidden: true, "aria-hidden": "true" });
// Critical events of the live game, as transient cards (0.8 gateways).
const alerts = h("div", { class: "alerts", role: "log", "aria-live": "polite", "aria-label": "Critical alerts" });
const replayBanner = h("div", { class: "banner replay", hidden: true });
// The start of each turn phase: round, phase and who won initiative, for a few seconds (0.8 gateways).
const turnBanner = h("div", { class: "banner turn", hidden: true, role: "status" });
// D3 (Solaris VII play UI): the combat readout up front — initiative, hits with armor left, heat warnings.
const combatBar = h("div", { class: "combat-readout", hidden: true, role: "region", "aria-label": "Combat readout" });
// U-R5: the readout covers the board on a busy round, so it folds down to its
// header and remembers that (localStorage, as the coach marks do).
const combatPanel = collapsible(combatBar, { id: "combat-readout", title: "Combat readout", storage: localStore() });
// The live region is the body, not the whole panel: the readout's changes are
// worth announcing, the fold button's own label is not.
combatPanel.body.setAttribute("aria-live", "polite");
const boardWrap = h(
  "div",
  { class: "board-wrap" },
  canvas,
  boardTitle,
  boardTabs,
  combatBar,
  banner,
  replayBanner,
  turnBanner,
  hoverCard,
  alerts,
  empty,
  h("div", { class: "board-hud" }, h("div", { class: "zoom" }, zoomIn, zoomOut, zoomFit, fireBtn), info),
);
// Shown whenever the gateway serves MegaMek unit icons: their licence requires visible attribution.
const artCredit = h(
  "div",
  { class: "art-credit", hidden: true },
  "Unit art: MegaMek project artists · ",
  h("a", { href: ART_LICENSE_URL, target: "_blank", rel: "noopener license" }, ART_LICENSE),
  " · non-commercial · ",
  h("a", { class: "credits-link", href: ART_CREDITS_PATH, target: "_blank", rel: "noopener" }, "credits"),
);
boardWrap.append(artCredit);
const side = h("aside", { class: "side" });
const toast = h("div", { class: "toast", role: "status" });
// What to do now: always under the header, driven by the live phase, whose turn it is and this connection's role.
const strip = new GuideStrip();
// Every control, by phase, rendered from the controls registry (guide/controls.ts); ? / H or the strip's button.
const help = new HelpPanel({ tour: () => coach.show() });
// The strip's actions: the same as Esc / Enter (and the existing seat-leave / launcher link), labelled and explained.
const undoBtn = h("button", { class: "small", "aria-keyshortcuts": "Escape" }, "Undo");
const doneBtn = h("button", { class: "small primary", "aria-keyshortcuts": "Enter" }, "Done");
const leaveBtn = back ? h("a", { class: "small button", href: back }, "Leave game") : h("button", { class: "small" }, "Leave game");
strip.actions.append(undoBtn, doneBtn, leaveBtn, help.button);
document.getElementById("app")!.append(header, strip.el, h("main", {}, boardWrap, side, help.el), toast);

// ---------------------------------------------------------------------------------------------------------------
// Board, units, panels
// ---------------------------------------------------------------------------------------------------------------

let latest: StateFrame | null = null;

const board = new BoardCanvas(canvas, {
  hover(hex) {
    play.hover(hex);
    const data = hex ? board.hexData(hex.x, hex.y) : undefined;
    const hovered = hex ? units.unitsInHex(hex.x, hex.y) : [];
    const here = hovered.map((u) => u.name);
    showHoverCard(hovered[0]);
    // 0.9: the minefields this view knows of in the hex.
    const mined = hex ? describeMines(mines.at(hex.x, hex.y), latest?.players ?? []) : "";
    info.textContent =
      data && hex
        ? `${hexLabel(hex.x, hex.y)}  (${hex.x},${hex.y})  level ${data.elevation}  ${describeTerrain(data)}${mined ? "  ·  " + mined : ""}${here.length ? "  ·  " + here.join(", ") : ""}`
        : "–";
  },
  click(hex, at) {
    const unit = units.unitAt(at, performance.now()) ?? (hex ? units.unitsInHex(hex.x, hex.y)[0] : undefined);
    const here = hex ? units.unitsInHex(hex.x, hex.y) : [];
    if (play.click(hex, unit && !here.includes(unit) ? [unit, ...here] : here)) return;
    select(unit ? unit.id : null);
  },
});
// Clicking the board puts the keyboard back on the game: a button focused earlier must not catch Enter / Space.
canvas.addEventListener("pointerdown", () => {
  const focused = document.activeElement;
  if (focused instanceof HTMLButtonElement || focused instanceof HTMLAnchorElement) focused.blur();
});
const overlay = new OverlayLayer(() => board.requestDraw());
board.addLayer(overlay);
const attacks = new AttackLayer(() => board.requestDraw());
board.addLayer(attacks);
const units = new UnitLayer(() => board.requestDraw());
board.addLayer(units);
// Minefields over the units, in the hex's lower left: a unit standing in one shouldn't hide it.
const mines = new MineLayer(() => board.requestDraw());
board.addLayer(mines);

let sendRequest: (request: import("./protocol").ClientRequest) => boolean = () => false;
const requests = new Requests((r) => sendRequest(r));
const play = new PlayController({
  requests,
  overlay,
  select,
  toast: (text) => showToast(text),
  changed: () => refreshGuide(),
});
const unitPanel = new UnitPanel(select);
const playersPanel = new PlayersPanel();
const logPanel = new LogPanel();
side.append(play.section, playersPanel.section, unitPanel.detailSection, unitPanel.listSection, logPanel.section);

function showHoverCard(unit: UnitView | undefined): void {
  const doll = unit ? locationReadout(unit) : null;
  hoverCard.hidden = !doll;
  if (unit && doll) replace(hoverCard, h("div", { class: "hc-title" }, unit.name), doll);
}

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

/** Draws a state frame. A replayed (scrubbed-to) frame is only looked at: orders stay with the live game. */
function render(state: StateFrame, replay = false): void {
  latest = state;
  players.remember(state);
  replayBanner.hidden = !replay;
  replayBanner.textContent = replay ? `Replay · ${ReplayBuffer.label(state)} — L or Live to return` : "";
  phase.v.textContent = state.phase.replace(/_/g, " ");
  // Before the first initiative (the minefield phase) the engine's round is 0 or -1: show none.
  round.v.textContent = state.round > 0 ? String(state.round) : "–";
  // The engine leaves the last turn set through report phases; only show who acts while a turn phase runs.
  const turnPhase = TURN_PHASES.has(state.phase);
  const actingId = turnPhase ? state.activePlayerId : undefined;
  const acting = state.players.find((p) => p.id === actingId);
  active.v.replaceChildren(
    ...(acting
      ? [h("span", { class: "swatch", style: `background:${playerColour(state.players, acting.id)}` }), acting.name]
      : [turnPhase ? (state.activePlayer ?? "–") : "–"]),
  );
  const mySeat = seatPanel.current;
  if (!replay) play.update(state);
  const myTurn = mySeat !== null && ACTING_MODES.has(play.mode);
  document.title = `${myTurn ? "▶ " : ""}${state.phase.replace(/_/g, " ")}${state.round > 0 ? ` · R${state.round}` : ""} — MegaMek ${mySeat ? mySeat.playerName : "Spectator"}`;
  if (!replay) seatPanel.update(state);
  brand.textContent = mySeat ? `MegaMek · ${mySeat.playerName}` : "MegaMek Spectator";

  const boards = boardsFor(state);
  const shown = boards.find((b) => b.id === shownBoardId) ?? boards[0];
  shownBoardId = shown?.id ?? 0;
  board.setBoard(shown);
  renderBoardTabs(state, boards);
  const hasBoard = Boolean(shown?.width);
  empty.hidden = hasBoard;
  if (!hasBoard) empty.textContent = state.phase === "lounge" ? "In the lobby — waiting for the next game…" : "No board in this game state.";
  banner.hidden = !(hasBoard && (state.phase === "lounge" || state.phase === "victory"));
  if (state.phase === "victory") replace(banner, victoryText(state, players.all), backLink());
  else banner.textContent = "Lobby — waiting for the next game";
  banner.classList.toggle("victory", state.phase === "victory");
  boardTitle.textContent = shown
    ? `${shown.name} · ${shown.width}×${shown.height}${boards.length > 1 ? ` · board ${boards.indexOf(shown) + 1} of ${boards.length}` : ""}`
    : "";

  attacks.update(state.gameId, state.attacks, state.units, shownBoardId, performance.now());
  units.tweenMs = tweenFor(playback.effectiveStep);
  units.update(state.units, state.players, shownBoardId, actingId, performance.now());
  // The engine keys minefields by hex only (no board), so they are shown on the first board.
  mines.update(shownBoardId === (state.boards[0]?.id ?? 0) ? state.minefields : undefined, state.players);
  const readout = combatReadout(state);
  combatBar.hidden = !readout;
  replace(combatPanel.body, readout);
  // Folded, the header still says who won initiative this round.
  const init = initiativeRows(state);
  const won = init.find((r) => r.won);
  combatPanel.setSummary(won ? `Round ${state.round} · ${won.name}` : null);
  unitPanel.update(state);
  playersPanel.update(state);
  logPanel.update(state);
  const selected = state.units.find((u) => u.id === unitPanel.selected);
  board.setHighlight(selected?.pos ?? null);
  if (!replay) {
    announcePhase(state);
    showAlerts(state);
  }
  framesShown++;
  updateQueue();
  refreshGuide();
  if (!replay) maybeShowTour();
}

// ---------------------------------------------------------------------------------------------------------------
// Guidance: the strip follows the live game (a replayed frame only adds a "replay" note) and this connection's role.
// ---------------------------------------------------------------------------------------------------------------

// First visit: four numbered rings (strip, board, orders, help) and a card; once, unless re-opened from help.
const coach = new CoachMarks(coachMarks, localStore);
document.body.append(coach.el);
let tourChecked = false;

function coachMarks(): CoachMark[] {
  const seated = seatPanel.current !== null;
  const canSit = !seated && helloSeats && !!liveFrame && openSeats(liveFrame.players).length > 0;
  const orders = seated ? COACH_TEXT.ordersSeated : canSit ? COACH_TEXT.ordersWatching : COACH_TEXT.ordersSide;
  return [
    { ...(seated ? COACH_TEXT.strip : COACH_TEXT.stripWatching), el: strip.el.querySelector(".guide-line") },
    { ...COACH_TEXT.board, el: boardWrap },
    { ...orders, el: seated ? play.section : canSit ? seatPanel.el : side },
    { ...COACH_TEXT.help, el: help.button },
  ];
}

/** Shows the tour once there is a board to point at (a moment later, so a ?seat= join settles the layout first). */
function maybeShowTour(): void {
  if (tourChecked || !empty.hidden) return;
  tourChecked = true;
  if (autoShowTour(location.search, localStore())) setTimeout(() => coach.show(), 700);
}
window.addEventListener("resize", () => coach.reposition());

const alertFeed = new AlertFeed();
const MAX_ALERTS = 4;

/** New critical events of the live game become cards that fade out after a while (longer for the worst). */
function showAlerts(state: StateFrame): void {
  for (const event of alertFeed.take(state)) {
    const card = alertCard(event, state);
    alerts.append(card);
    while (alerts.childElementCount > MAX_ALERTS) alerts.firstElementChild!.remove();
    setTimeout(() => card.remove(), eventStyle(event.kind).ms);
  }
}

let announced = "";
let turnBannerTimer: ReturnType<typeof setTimeout> | undefined;

/** When a turn phase (or the initiative report) starts: "Round 3 · Movement — Blackhearts won initiative …". */
function announcePhase(state: StateFrame): void {
  const key = `${state.gameId}|${state.round}|${state.phase}`;
  if (key === announced) return;
  announced = key;
  const turnPhase = TURN_PHASES.has(state.phase) || state.phase === "initiative_report";
  const summary = initiativeSummary(state);
  if (!turnPhase || state.round < 1) return;
  replace(
    turnBanner,
    h("b", {}, `Round ${state.round} · ${state.phase.replace(/_/g, " ")}`),
    summary ? h("span", {}, summary) : null,
  );
  turnBanner.hidden = false;
  clearTimeout(turnBannerTimer);
  turnBannerTimer = setTimeout(() => (turnBanner.hidden = true), 6000);
}

let connectionState: ConnectionStatus = "connecting";
let helloSpectators = true;
let helloSeats = false;

function refreshGuide(): void {
  const seat = seatPanel.current;
  const live = liveFrame;
  const guidance = guidanceFor({
    connection: connectionState,
    state: live,
    playerId: seat?.playerId ?? null,
    mode: play.mode,
    step: play.step,
    unit: play.actorUnit,
    replay: replayIndex !== null && latest ? ReplayBuffer.label(latest) : null,
    spectators: helloSpectators,
    openSeats: helloSeats && !!live && openSeats(live.players).length > 0,
    conceded: seatPanel.isConceded,
    victory: live ? victoryText(live, players.all) : "",
    back: back ? backText : null,
  });
  strip.show(guidance);
  boardWrap.classList.toggle("my-turn", guidance.tone === "act");
  help.setPhase(live?.phase ?? null);
  coach.reposition();
  const acting = live && TURN_PHASES.has(live.phase) ? live.players.find((p) => p.id === live.activePlayerId) : undefined;
  const actions = actionStates({
    seated: seat !== null,
    connected: connectionState === "open",
    mode: play.mode,
    step: play.step,
    phase: live?.phase ?? null,
    canUndo: play.canUndo,
    unit: play.actorUnit?.name ?? null,
    chosen: play.chosenCount,
    acting: acting?.name ?? null,
    conceded: seatPanel.isConceded,
    back: back ? backText : null,
  });
  showAction(doneBtn, "Done", actions.done);
  showAction(undoBtn, "Undo", actions.undo);
  showAction(leaveBtn, "Leave game", actions.leave);
}

/** A disabled action stays focusable and keeps its tooltip (aria-disabled, not disabled), so it can say why. */
function showAction(el: HTMLElement, label: string, state: ActionState): void {
  el.hidden = !state.shown;
  el.setAttribute("aria-disabled", String(!state.enabled));
  el.title = state.title;
  const text = state.hint ? `${label} · ${state.hint}` : label;
  if (el.textContent !== text) el.textContent = text;
}

function actionAllowed(el: HTMLElement, e: Event): boolean {
  if (el.getAttribute("aria-disabled") !== "true") return true;
  e.preventDefault();
  return false;
}
undoBtn.addEventListener("click", (e) => actionAllowed(undoBtn, e) && play.cancel());
doneBtn.addEventListener("click", (e) => actionAllowed(doneBtn, e) && play.confirm());
leaveBtn.addEventListener("click", (e) => {
  // The launcher link navigates by itself; without one, Leave game is the seat's own Leave.
  if (actionAllowed(leaveBtn, e) && !back) seatPanel.leave();
});

// ---------------------------------------------------------------------------------------------------------------
// Boards: board frames arrive outside the playback queue and are kept by revision, so a queued state is always drawn
// on the map it was taken with.
// ---------------------------------------------------------------------------------------------------------------

const MAX_BOARD_REVISIONS = 8;
const boardFrames = new Map<number, BoardFrame>();
let shownBoardId = 0;

function storeBoards(frame: BoardFrame): void {
  boardFrames.set(frame.revision, frame);
  while (boardFrames.size > MAX_BOARD_REVISIONS) boardFrames.delete(Math.min(...boardFrames.keys()));
}

function boardsFor(state: StateFrame): BoardView[] {
  const exact = boardFrames.get(state.boardRevision);
  if (exact) return exact.boards;
  // Not expected (the gateway sends a board frame before the first state that names it); fall back to the newest
  // map of the same game.
  const sameGame = [...boardFrames.values()].filter((f) => f.gameId === state.gameId);
  return sameGame.length ? sameGame.reduce((a, b) => (a.revision > b.revision ? a : b)).boards : [];
}

function renderBoardTabs(state: StateFrame, boards: BoardView[]): void {
  boardTabs.hidden = boards.length < 2;
  if (boards.length < 2) return;
  const counts = new Map<number, number>();
  for (const u of state.units) if (u.pos && !u.removed) counts.set(u.boardId, (counts.get(u.boardId) ?? 0) + 1);
  replace(
    boardTabs,
    ...boards.map((b) => {
      const tab = h(
        "button",
        { class: "small", "aria-pressed": String(b.id === shownBoardId), title: `${b.name} (${b.width}×${b.height})` },
        `${b.name}${counts.get(b.id) ? ` · ${counts.get(b.id)}` : ""}`,
      );
      tab.addEventListener("click", () => {
        shownBoardId = b.id;
        if (latest) render(latest);
        board.fit();
      });
      return tab;
    }),
  );
}

const players = new KnownPlayers();

// ---------------------------------------------------------------------------------------------------------------
// Playback controls
// ---------------------------------------------------------------------------------------------------------------

let framesShown = 0;
let framesReceived = 0;
// ---------------------------------------------------------------------------------------------------------------
// Replay: every received state of the current game is kept; the scrubber shows any of them while live frames keep
// arriving (and keep being shown once the viewer returns to live).
// ---------------------------------------------------------------------------------------------------------------

const replayBuffer = new ReplayBuffer();
/** Index in `history` being looked at, or null when following the live game. */
let replayIndex: number | null = null;
let liveFrame: StateFrame | null = null;

function showLive(frame: StateFrame): void {
  liveFrame = frame;
  if (replayIndex === null) render(frame);
  updateScrubber();
}

function replayAt(index: number): void {
  if (replayBuffer.length === 0) return;
  replayIndex = Math.max(0, Math.min(replayBuffer.length - 1, index));
  render(replayBuffer.at(replayIndex)!, true);
  updateScrubber();
}

function backToLive(): void {
  replayIndex = null;
  if (liveFrame) render(liveFrame);
  updateScrubber();
}

function updateScrubber(): void {
  scrubber.max = String(Math.max(0, replayBuffer.length - 1));
  scrubber.disabled = replayBuffer.length < 2;
  const at = replayIndex ?? (liveFrame ? replayBuffer.indexOfSeq(liveFrame.seq) : replayBuffer.length - 1);
  scrubber.value = String(at);
  scrubber.classList.toggle("replaying", replayIndex !== null);
}

scrubber.addEventListener("input", () => {
  const i = Number(scrubber.value);
  const liveIndex = liveFrame ? replayBuffer.indexOfSeq(liveFrame.seq) : replayBuffer.length - 1;
  if (i >= liveIndex && replayIndex !== null) backToLive();
  else replayAt(i);
});

const playback = new Playback<StateFrame>(stepFromQuery(location.search), { show: showLive, changed: updateQueue });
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
liveBtn.addEventListener("click", () => {
  if (replayIndex !== null) backToLive();
  playback.flush();
});

zoomIn.addEventListener("click", () => board.zoomBy(1.25));
zoomOut.addEventListener("click", () => board.zoomBy(0.8));
zoomFit.addEventListener("click", () => board.fit());
function toggleFire(): void {
  attacks.visible = !attacks.visible;
  fireBtn.setAttribute("aria-pressed", String(attacks.visible));
  board.requestDraw();
}
fireBtn.addEventListener("click", toggleFire);

// Keys come from the controls registry: keyAction() maps a press to a control id, and this table must handle exactly
// the ids that have keys (the compiler checks), so the help panel can't drift from what the keys do.
const keyHandlers: Record<KeyAction, (e: KeyboardEvent) => void> = {
  help: () => help.toggle(),
  confirm: (e) => {
    e.preventDefault(); // a mouse-focused button must not also be clicked by this Enter
    play.confirm();
  },
  cancel: () => {
    if (help.open) help.toggle(false);
    else if (!play.cancel()) select(null);
  },
  "step-forward": () => play.addStep("forwards"),
  "step-back": () => play.addStep("backwards"),
  "undo-step": (e) => {
    if (play.undoStep()) e.preventDefault();
  },
  "rotate-right": () => play.rotate(1),
  "rotate-left": () => play.rotate(-1),
  "fire-hold": () => play.holdTarget(),
  "zoom-in": () => board.zoomBy(1.25),
  "zoom-out": () => board.zoomBy(0.8),
  "zoom-fit": () => board.fit(),
  "fire-lines": () => toggleFire(),
  "replay-back": () =>
    replayAt((replayIndex ?? (liveFrame ? replayBuffer.indexOfSeq(liveFrame.seq) : replayBuffer.length)) - 1),
  "replay-forward": () => {
    if (replayIndex === null) playback.next();
    else if (replayIndex + 1 >= replayBuffer.indexOfSeq(liveFrame?.seq ?? Infinity)) backToLive();
    else replayAt(replayIndex + 1);
  },
  live: () => {
    if (replayIndex !== null) backToLive();
    playback.flush();
  },
  pause: (e) => {
    e.preventDefault();
    playback.setPaused(!playback.paused);
  },
};

/** A button or link the user reached with the keyboard: Enter / Space activate it, not a game control. */
function keyboardFocused(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLButtonElement || target instanceof HTMLAnchorElement)) return false;
  try {
    return target.matches(":focus-visible");
  } catch {
    return true;
  }
}

window.addEventListener("keydown", (e) => {
  // The tour's card handles its own keys (its Esc must not also drop a plan once the card has closed).
  if (coach.open || e.defaultPrevented) return;
  if (e.target instanceof HTMLInputElement || e.target instanceof HTMLSelectElement || e.metaKey || e.ctrlKey) return;
  if ((e.key === "Enter" || e.key === " ") && keyboardFocused(e.target)) return;
  const action = keyAction(e);
  if (action) keyHandlers[action](e);
});

let toastTimer: ReturnType<typeof setTimeout> | undefined;
function showToast(text: string): void {
  toast.textContent = text;
  toast.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("show"), 5000);
}

function setConnection(status: ConnectionStatus, label: string, title = ""): void {
  const changed = status !== connectionState;
  connectionState = status;
  if (changed) refreshGuide();
  connEl.className = `conn ${status}`;
  connEl.querySelector(".label")!.textContent = label;
  if (title) connEl.title = title;
}

// ---------------------------------------------------------------------------------------------------------------
// Data source
// ---------------------------------------------------------------------------------------------------------------

let serverInfo = "";
let dropConnection: () => void = () => {};
const seatPanel = new SeatPanel((r) => void sendRequest(r), onSeatChanged);
header.querySelector(".seat-slot")!.replaceWith(seatPanel.el);

/** The connection switched feeds (spectator <-> seat): start over from the new feed's board and state. */
function onSeatChanged(seat: Seat | null): void {
  requests.cancelAll("seat changed");
  play.setSeat(seat?.playerId ?? null);
  boardFrames.clear();
  playback.clear();
  replayBuffer.clear();
  replayIndex = null;
  liveFrame = null;
  latest = null;
  brand.textContent = seat ? `MegaMek · ${seat.playerName}` : "MegaMek Spectator";
  refreshGuide();
}

if (params.has("demo")) {
  // Offline: render the captured sample frame (docs/sample-state-frame.json) without a gateway.
  setConnection("open", "demo (sample frame)");
  resyncBtn.disabled = true;
  Promise.all([import("../../docs/sample-board-frame.json"), import("../../docs/sample-state-frame.json")]).then(
    ([b, st]) => {
      storeBoards(b.default as unknown as BoardFrame);
      playback.push(st.default as unknown as StateFrame);
    },
  );
} else {
  const url = resolveSocketUrl(location, import.meta.env.DEV);
  const gatewayBase = gatewayHttpBase(url);
  units.icons = new IconCache(gatewayBase, () => board.requestDraw());
  artCredit.querySelector<HTMLAnchorElement>(".credits-link")!.href = gatewayBase + ART_CREDITS_PATH;
  const connection = new Connection(
    url,
    {
      status(s, detail) {
        if (s !== "open") requests.cancelAll("connection lost");
        if (s === "open") setConnection(s, "live", `${url}${serverInfo ? `\n${serverInfo}` : ""}`);
        else if (s === "connecting") setConnection(s, "connecting…", url);
        else setConnection(s, "offline", detail);
        resyncBtn.disabled = s !== "open";
      },
      hello(f) {
        serverInfo = `${f.server} · ${f.protocol} · connection #${f.connectionId}${f.gameAttached ? "" : " · no game attached yet"}`;
        connEl.title = `${url}\n${serverInfo}`;
        artCredit.hidden = !f.unitArt;
        helloSpectators = f.spectators;
        helloSeats = f.seats;
        if (!f.spectators) {
          empty.hidden = false;
          empty.textContent = f.watchToken
            ? "This bout is watched by link: open the watch link (or your join link) the campaign manager gave you."
            : "Spectating is off on this server — take a player's seat to see the game.";
        }
        const request = seatPanel.onHello(f);
        if (request) connection.send(request);
      },
      joined(f) {
        seatPanel.onJoined(f);
        showToast(`You are playing ${f.playerName}. You now see only what ${f.playerName} sees.`);
      },
      left() {
        seatPanel.onLeft();
        showToast("Seat given back; spectating.");
      },
      conceded() {
        seatPanel.onConceded();
        refreshGuide();
        showToast(
          back
            ? `You conceded; the game ends in a moment. Use “${backText}” when you're ready.`
            : "You conceded; the game ends in a moment.",
        );
      },
      boards(f) {
        storeBoards(f);
      },
      state(f) {
        framesReceived++;
        replayBuffer.push(f);
        playback.push(f);
        updateScrubber();
      },
      error(f) {
        console.warn(`gateway error ${f.code}: ${f.message}`);
        const retry = seatPanel.onError(f.code);
        if (retry) connection.send(retry);
        showToast(`Gateway: ${f.message} (${f.code})`);
      },
      reply(f) {
        requests.receive(f);
      },
      latency(ms) {
        setConnection("open", `live · ${Math.round(ms)} ms`, `${url}\n${serverInfo}`);
      },
    },
    import.meta.env.DEV,
  );
  sendRequest = (r) => connection.send(r);
  dropConnection = () => {
    connection.stop();
    connection.start();
  };
  resyncBtn.addEventListener("click", () => connection.resync());
  connection.start();
}
updateQueue();

// ?debug: a handle for scripted UI checks (hex -> page coordinates, current state and orders).
if (params.has("debug")) {
  (window as unknown as Record<string, unknown>).mmDebug = {
    hexToPage(x: number, y: number) {
      const c = hexCenter(x, y);
      const p = board.toScreen(c);
      const r = canvas.getBoundingClientRect();
      return { x: r.left + p.x, y: r.top + p.y };
    },
    state: () => latest,
    orders: () => play.mode,
    /** Simulates a dropped connection: the socket closes and the client reconnects (and resumes its seat). */
    dropConnection: () => dropConnection(),
    replayAt,
    backToLive,
    historyLength: () => replayBuffer.length,
  };
}
