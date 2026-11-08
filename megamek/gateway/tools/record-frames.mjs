// MegaMek web gateway spike: headless spectator that records every frame (GPLv3, part of MegaMek).
//
//   node megamek/gateway/tools/record-frames.mjs [ws://localhost:8080/ws] [seconds=60] [out.jsonl]
//
// Prints one summary line per frame and, if an output file is given, writes every raw frame as one JSON line.
// Requires Node 22+ (global WebSocket).
import { appendFileSync, writeFileSync } from "node:fs";

const url = process.argv[2] ?? "ws://localhost:8080/ws";
const seconds = Number(process.argv[3] ?? 60);
const out = process.argv[4];
if (out) writeFileSync(out, "");

const socket = new WebSocket(url);
let frames = 0;
const phases = new Set();
let lastUnits = "";

socket.onopen = () => console.log(`connected to ${url}; recording for ${seconds}s`);
socket.onerror = (e) => console.error("socket error", e.message ?? e);
socket.onclose = () => console.log("closed");
socket.onmessage = (event) => {
  frames++;
  const text = String(event.data);
  if (out) appendFileSync(out, text + "\n");
  const f = JSON.parse(text);
  if (f.type === "board") {
    const maps = (f.boards ?? []).map((b) => `${b.id}:${b.name} ${b.width}x${b.height} (${b.hexes.length} hexes)`);
    console.log(`#${frames} board rev=${f.revision} ${maps.join(", ")} (${text.length} B)`);
    return;
  }
  if (f.type !== "state") {
    console.log(`#${frames} ${f.type} ${JSON.stringify(f)}`);
    return;
  }
  phases.add(f.phase);
  const units = (f.units ?? [])
    .map((u) => `${u.id}:${u.pos ? u.pos.x + "," + u.pos.y : "-"}f${u.facing} A${u.armorRemaining} H${u.heat}`
      + (u.destroyed ? " DEAD" : "") + (u.removed ? " OUT" : ""))
    .join(" | ");
  const changed = units !== lastUnits ? " *units changed*" : "";
  lastUnits = units;
  console.log(`#${frames} seq=${f.seq} r${f.round} ${f.phase} active=${f.activePlayer ?? "-"} ${units} log=${(f.log ?? []).length} attacks=${(f.attacks ?? []).length}${f.victory ? " victory=" + JSON.stringify(f.victory) : ""}${changed} (${text.length} B)`);
};

setTimeout(() => {
  console.log(`SUMMARY frames=${frames} phases=${[...phases].join(",")}`);
  socket.close();
  process.exit(0);
}, seconds * 1000);
