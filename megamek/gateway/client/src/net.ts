// MegaMek spectator client - WebSocket connection to the gateway. GPLv3, part of MegaMek.
import { isReply, type ReplyFrame } from "./play/requests";
import {
  PROTOCOL,
  parseFrame,
  validate,
  type BoardFrame,
  type ClientRequest,
  type ConcededFrame,
  type ErrorFrame,
  type HelloFrame,
  type JoinedFrame,
  type LeftFrame,
  type RecordName,
  type StateFrame,
} from "./protocol";

export type ConnectionStatus = "connecting" | "open" | "closed";

export interface ConnectionEvents {
  status(status: ConnectionStatus, detail: string): void;
  hello(frame: HelloFrame): void;
  /** Every map with its hexes; sent on connect and whenever a map changes, before the states that use it. */
  boards(frame: BoardFrame): void;
  state(frame: StateFrame): void;
  /** This connection took (or resumed) a seat. */
  joined(frame: JoinedFrame): void;
  /** This connection gave its seat back. */
  left(frame: LeftFrame): void;
  /** This connection's player conceded the game. */
  conceded(frame: ConcededFrame): void;
  error(frame: ErrorFrame): void;
  /** A reply to a seat command (ack, envelope, plan); correlated by requestId. */
  reply(frame: ReplyFrame): void;
  /** Round-trip time of the last ping, in ms. */
  latency(ms: number): void;
}

const PING_EVERY_MS = 10_000;

/** Reply frame type -> its record in COMMAND_RECORDS, for the dev-build drift check. */
const REPLY_RECORDS: Record<string, RecordName> = {
  ack: "Ack",
  moveEnvelope: "MoveEnvelope",
  movePlan: "MovePlan",
  attackPlan: "AttackPlan",
  physicalPlan: "PhysicalPlan",
  deployEnvelope: "DeployEnvelope",
};
const MAX_BACKOFF_MS = 10_000;

/**
 * Where to connect: `?ws=<url>` wins; the Vite dev server (another origin) defaults to the gateway on
 * ws://localhost:8080/ws; a build served by the gateway uses its own origin.
 */
export function resolveSocketUrl(location: Pick<Location, "search" | "protocol" | "host">, dev: boolean): string {
  const params = new URLSearchParams(location.search);
  const override = params.get("ws");
  const proto = location.protocol === "https:" ? "wss:" : "ws:";
  const base = override ?? (dev ? "ws://localhost:8080/ws" : `${proto}//${location.host}/ws`);
  // 0.10: a bout's watch link (?watch=<spectator token>) is presented when the socket opens.
  const watch = params.get("watch");
  if (!watch) return base;
  const url = new URL(base);
  url.searchParams.set("watch", watch);
  return url.href;
}

/** Keeps one socket open with exponential-backoff reconnects and a ping heartbeat. */
export class Connection {
  private socket: WebSocket | null = null;
  private backoff = 500;
  private pingTimer: number | undefined;
  private pingSentAt = 0;
  private stopped = false;
  private warnedDrift = false;
  private warnedBoardDrift = false;

  constructor(
    private readonly url: string,
    private readonly events: ConnectionEvents,
    private readonly checkContract: boolean,
  ) {}

  start(): void {
    this.stopped = false;
    this.open();
  }

  stop(): void {
    this.stopped = true;
    window.clearInterval(this.pingTimer);
    this.socket?.close();
  }

  /** Sends a request; false when the socket is not open (nothing is queued). */
  send(request: ClientRequest): boolean {
    if (this.socket?.readyState === WebSocket.OPEN) {
      if (request.type === "ping") this.pingSentAt = performance.now();
      this.socket.send(JSON.stringify(request));
      return true;
    }
    return false;
  }

  /** Asks the gateway to re-send its latest snapshot. */
  resync(): void {
    this.send({ type: "resync" });
  }

  get isOpen(): boolean {
    return this.socket?.readyState === WebSocket.OPEN;
  }

  private open(): void {
    this.events.status("connecting", this.url);
    let socket: WebSocket;
    try {
      socket = new WebSocket(this.url);
    } catch (e) {
      this.events.status("closed", `bad URL ${this.url}: ${String(e)}`);
      return;
    }
    this.socket = socket;
    socket.onopen = () => {
      this.backoff = 500;
      this.events.status("open", this.url);
      window.clearInterval(this.pingTimer);
      this.pingTimer = window.setInterval(() => this.send({ type: "ping" }), PING_EVERY_MS);
      this.send({ type: "ping" });
    };
    socket.onclose = (event) => {
      window.clearInterval(this.pingTimer);
      if (this.socket !== socket) return;
      this.socket = null;
      if (this.stopped) {
        this.events.status("closed", "stopped");
        return;
      }
      const wait = this.backoff;
      this.backoff = Math.min(this.backoff * 2, MAX_BACKOFF_MS);
      this.events.status("closed", `closed (${event.code}); retrying in ${(wait / 1000).toFixed(1)} s`);
      window.setTimeout(() => this.open(), wait);
    };
    // onerror is always followed by onclose, which does the reporting and reconnecting.
    socket.onerror = () => {};
    socket.onmessage = (event) => this.onMessage(String(event.data));
  }

  private onMessage(text: string): void {
    let frame;
    try {
      frame = parseFrame(text);
    } catch (e) {
      console.warn("Ignoring unparseable frame", e);
      return;
    }
    switch (frame.type) {
      case "hello":
        if (frame.protocol !== PROTOCOL) {
          console.warn(`Gateway speaks ${frame.protocol}; this client was written for ${PROTOCOL}`);
        }
        this.events.hello(frame);
        break;
      case "board":
        if (this.checkContract && !this.warnedBoardDrift) {
          const problems = validate(frame, "Boards");
          if (problems.length) {
            this.warnedBoardDrift = true;
            console.warn("board frame does not match src/protocol.ts:", problems.slice(0, 20));
          }
        }
        this.events.boards(frame);
        break;
      case "state":
        if (this.checkContract && !this.warnedDrift) {
          const problems = validate(frame, "State");
          if (problems.length) {
            this.warnedDrift = true;
            console.warn("state frame does not match src/protocol.ts:", problems.slice(0, 20));
          }
        }
        this.events.state(frame);
        break;
      case "joined":
        this.events.joined(frame);
        break;
      case "left":
        this.events.left(frame);
        break;
      case "conceded":
        this.events.conceded(frame);
        break;
      case "error":
        this.events.error(frame);
        break;
      case "pong":
        if (this.pingSentAt) this.events.latency(performance.now() - this.pingSentAt);
        break;
      default:
        if (isReply(frame)) {
          if (this.checkContract) {
            const name = REPLY_RECORDS[frame.type];
            const problems = name ? validate(frame, name) : [];
            if (problems.length) console.warn(`${frame.type} reply does not match src/protocol.ts:`, problems.slice(0, 20));
          }
          this.events.reply(frame);
        } else {
          console.warn("Unknown frame type", (frame as { type: string }).type);
        }
    }
  }
}
