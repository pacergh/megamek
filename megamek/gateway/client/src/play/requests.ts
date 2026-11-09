// MegaMek web client - request/reply correlation for seat commands (protocol 0.4+). GPLv3, part of MegaMek.
//
// Every command request carries a requestId; the gateway echoes it in the reply (ack, moveEnvelope, movePlan,
// attackPlan, physicalPlan, deployEnvelope). This turns that into promises, and lets a caller drop replies to
// superseded queries (a hover plan that is no longer under the cursor).
import type { CommandRequest, ServerFrame } from "../protocol";

/** Reply frames, by the request type they answer. */
export type ReplyFrame = Extract<
  ServerFrame,
  { type: "ack" | "moveEnvelope" | "movePlan" | "attackPlan" | "physicalPlan" | "deployEnvelope" | "mineAllotment" }
>;

const REPLY_TYPES = new Set(["ack", "moveEnvelope", "movePlan", "attackPlan", "physicalPlan", "deployEnvelope", "mineAllotment"]);

export function isReply(frame: ServerFrame): frame is ReplyFrame {
  return REPLY_TYPES.has(frame.type);
}

interface Pending {
  resolve(frame: ReplyFrame): void;
  reject(error: Error): void;
  timer: ReturnType<typeof setTimeout>;
}

export class RequestError extends Error {
  constructor(
    message: string,
    readonly code: string,
  ) {
    super(message);
  }
}

export class Requests {
  private next = 1;
  private readonly pending = new Map<string, Pending>();

  constructor(
    private readonly send: (request: CommandRequest) => boolean,
    private readonly timeoutMs = 15_000,
    private readonly prefix = `c${Math.floor(Math.random() * 1e6).toString(36)}-`,
  ) {}

  /** Sends a request and resolves with its reply; rejects if the socket is down or nothing comes back in time. */
  request<T extends ReplyFrame = ReplyFrame>(request: CommandRequest): Promise<T> {
    const requestId = `${this.prefix}${this.next++}`;
    return new Promise<T>((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(requestId);
        reject(new RequestError(`No reply to ${request.type}`, "timeout"));
      }, this.timeoutMs);
      this.pending.set(requestId, { resolve: resolve as (f: ReplyFrame) => void, reject, timer });
      if (!this.send({ ...request, requestId })) {
        clearTimeout(timer);
        this.pending.delete(requestId);
        reject(new RequestError("Not connected", "offline"));
      }
    });
  }

  /** Feeds a reply frame in; returns true when it answered a pending request. */
  receive(frame: ReplyFrame): boolean {
    const id = frame.requestId;
    const pending = id === null ? undefined : this.pending.get(id);
    if (!pending) return false;
    this.pending.delete(id!);
    clearTimeout(pending.timer);
    pending.resolve(frame);
    return true;
  }

  /** Fails every pending request (connection lost, seat changed). */
  cancelAll(reason: string): void {
    for (const [id, p] of this.pending) {
      clearTimeout(p.timer);
      p.reject(new RequestError(reason, "cancelled"));
      this.pending.delete(id);
    }
  }

  get size(): number {
    return this.pending.size;
  }
}

/** Keeps only the newest of a stream of queries: older replies resolve to null. */
export class Latest {
  private generation = 0;

  async run<T>(query: () => Promise<T>): Promise<T | null> {
    const mine = ++this.generation;
    const result = await query();
    return mine === this.generation ? result : null;
  }

  /** Invalidates every query in flight. */
  reset(): void {
    this.generation++;
  }
}
