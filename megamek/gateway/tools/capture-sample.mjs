// Captures the contract test's sample frames from a live gateway: the first `state` frame of a round >= MIN_ROUND in
// PHASE that has resolved attacks (with at least one hit), and the `board` frame it names. Writes them to
// docs/sample-state-frame.json and docs/sample-board-frame.json. Run against a bot game, e.g.
//
//   ./gradlew :megamek:runGateway -PgatewayArgs="--scenario gateway/scenarios/GatewaySpikeDuel.mms --bots --pace 0 -port 2346"
//   node megamek/gateway/tools/capture-sample.mjs [ws://localhost:8080/ws] [phase=firing_report] [minRound=3] [events]
//
// With "events", only a frame that also has critical events (0.8 `events`) will do; run the server with --loop.
//
// GPLv3, part of MegaMek. Node 22+ (global WebSocket).
import { writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const url = process.argv[2] ?? "ws://localhost:8080/ws";
const phase = process.argv[3] ?? "firing_report";
const minRound = Number(process.argv[4] ?? 3);
const needEvents = process.argv[5] === "events";
const docs = resolve(dirname(fileURLToPath(import.meta.url)), "../docs");

const boards = new Map();
const socket = new WebSocket(url);
const timer = setTimeout(() => {
  console.error(`no ${phase} frame of round ${minRound}+ with a hit within 10 minutes`);
  process.exit(1);
}, 600_000);

socket.onopen = () => console.log(`connected to ${url}; waiting for ${phase}, round >= ${minRound}, with a hit`);
socket.onmessage = (event) => {
  const frame = JSON.parse(String(event.data));
  if (frame.type === "board") boards.set(frame.revision, frame);
  if (frame.type !== "state" || frame.phase !== phase || frame.round < minRound) return;
  if (!frame.attacks.some((a) => a.hit === true)) return;
  if (needEvents && !frame.events?.length) return;
  const board = boards.get(frame.boardRevision);
  if (!board || board.gameId !== frame.gameId) return;
  writeFileSync(resolve(docs, "sample-state-frame.json"), JSON.stringify(frame, null, 2) + "\n");
  writeFileSync(resolve(docs, "sample-board-frame.json"), JSON.stringify(board, null, 2) + "\n");
  console.log(`captured seq ${frame.seq}: ${frame.phase}, round ${frame.round}, ${frame.attacks.length} attacks, ${frame.events?.length ?? 0} events`);
  clearTimeout(timer);
  socket.close();
};
socket.onerror = (e) => {
  console.error("socket error", e.message ?? e);
  process.exit(1);
};
