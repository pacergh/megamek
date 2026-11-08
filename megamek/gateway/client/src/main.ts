// MegaMek spectator client - entry point. GPLv3, part of MegaMek.
import { Connection, resolveSocketUrl } from "./net";

const app = document.getElementById("app")!;
const status = document.createElement("pre");
app.append(status);

const lines: string[] = [];
const show = (line: string) => {
  lines.unshift(`${new Date().toLocaleTimeString()}  ${line}`);
  lines.length = Math.min(lines.length, 40);
  status.textContent = lines.join("\n");
};

const connection = new Connection(resolveSocketUrl(location, import.meta.env.DEV), {
  status: (s, detail) => show(`${s}: ${detail}`),
  hello: (f) => show(`hello ${f.protocol} from ${f.server}, spectator ${f.spectatorId}`),
  state: (f) => show(`state seq ${f.seq} ${f.phase} round ${f.round}, ${f.units.length} units`),
  error: (f) => show(`error ${f.code}: ${f.message}`),
  latency: (ms) => show(`pong ${ms.toFixed(0)} ms`),
}, import.meta.env.DEV);
connection.start();
