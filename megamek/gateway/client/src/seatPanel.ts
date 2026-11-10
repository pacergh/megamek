// MegaMek web client - taking a player's seat (protocol 0.3). GPLv3, part of MegaMek.
//
// A connection starts as a spectator (omniscient feed) unless the gateway disabled spectating. "Play as" takes a
// player's seat: the gateway connects an engine client for that player, and from then on this connection sees only
// what the server shows that player. The resume token is kept per browser tab (sessionStorage), so a reload or a
// dropped connection resumes the seat instead of losing it. ?seat=<player name> takes a seat on load.
// 0.10: a campaign bout with human seats hands each player a join link, ?seat=<faction>&token=<join token>, and
// everyone else a watch link, ?watch=<spectator token>; its seats open only with their own token (no "Play as").
import { playerColour } from "./colours";
import { h, replace } from "./dom";
import type { ClientRequest, HelloFrame, JoinedFrame, PlayerView, StateFrame } from "./protocol";

const STORAGE_KEY = "mm.seat";

export interface Seat {
  playerId: number;
  playerName: string;
  token: string;
}

/** The seat to resume in this tab, if any (storage may be unavailable: private mode, previews). */
export function loadSeat(storage: Pick<Storage, "getItem"> | null): Seat | null {
  try {
    const raw = storage?.getItem(STORAGE_KEY);
    if (!raw) return null;
    const seat = JSON.parse(raw) as Partial<Seat>;
    return typeof seat.token === "string" && typeof seat.playerId === "number" && typeof seat.playerName === "string"
      ? (seat as Seat)
      : null;
  } catch {
    return null;
  }
}

export function storeSeat(storage: Pick<Storage, "setItem" | "removeItem"> | null, seat: Seat | null): void {
  try {
    if (seat) storage?.setItem(STORAGE_KEY, JSON.stringify(seat));
    else storage?.removeItem(STORAGE_KEY);
  } catch {
    // Not fatal: the seat just won't survive a reload.
  }
}

/** Players a browser may take: nobody is connected for them. Observers without units are offered last. */
export function openSeats(players: readonly PlayerView[]): PlayerView[] {
  return players.filter((p) => p.ghost).sort((a, b) => Number(a.observer) - Number(b.observer) || a.id - b.id);
}

/** What to send right after hello: resume a stored seat, or join the one named by ?seat=, or nothing. */
export function initialSeatRequest(
  hello: HelloFrame,
  stored: Seat | null,
  seatParam: string | null,
  tokenParam: string | null = null,
): ClientRequest | null {
  if (!hello.seats) return null;
  if (stored) return { type: "resume", token: stored.token };
  if (seatParam) return joinRequest(seatParam, tokenParam);
  return null;
}

/** Joins by name, with the join link's token when there is one. */
export function joinRequest(seatParam: string, tokenParam: string | null): ClientRequest {
  return tokenParam ? { type: "join", player: seatParam, token: tokenParam } : { type: "join", player: seatParam };
}

const CONCEDE_QUESTION =
  "Concede this bout? Your opponent wins, and the result goes to the campaign. You can't take it back.";

/** Errors a refused concede can come back with (the button is offered again). */
const CONCEDE_ERRORS = new Set(["no-game", "game-over", "no-opponent", "concede-failed"]);

/** Concede is offered while a game is being played: not before it starts (lobby) nor once it is won. */
export function concedeShown(phase: string | null): boolean {
  return phase !== null && phase !== "lounge" && phase !== "victory";
}

function sessionStore(): Storage | null {
  try {
    return window.sessionStorage;
  } catch {
    return null;
  }
}

export class SeatPanel {
  readonly el = h("span", { class: "seat" });
  private hello: HelloFrame | null = null;
  private seat: Seat | null = loadSeat(sessionStore());
  private players: PlayerView[] = [];
  private phase: string | null = null;
  private pending = false;
  private readonly picker = h("select", { "aria-label": "Player seat to take" });
  private readonly keyInput = h("input", { type: "password", placeholder: "seat key", size: 8, "aria-label": "Seat key" });
  private readonly joinBtn = h("button", { class: "small", title: "Take this player's seat: you then see only what that player sees" }, "Play as");
  private readonly leaveBtn = h("button", { class: "small", title: "Give the seat back and spectate again" }, "Leave");
  private readonly concedeBtn = h(
    "button",
    { class: "small danger", title: "Give up the game: your opponent wins, and the result is reported" },
    "Concede",
  );
  /** The seated player conceded this game; cleared with the seat. */
  private conceded = false;

  constructor(
    private readonly send: (request: ClientRequest) => void,
    private readonly changed: (seat: Seat | null) => void,
  ) {
    this.joinBtn.addEventListener("click", () => {
      const id = Number(this.picker.value);
      if (!Number.isFinite(id) || this.pending) return;
      this.pending = true;
      const key = this.keyInput.value.trim();
      this.send(key ? { type: "join", playerId: id, key } : { type: "join", playerId: id });
      this.render();
    });
    this.leaveBtn.addEventListener("click", () => this.leave());
    this.concedeBtn.addEventListener("click", () => {
      if (this.conceded || !confirm(CONCEDE_QUESTION)) return;
      this.concedeBtn.disabled = true;
      this.send({ type: "concede" });
    });
    this.render();
  }

  get current(): Seat | null {
    return this.seat;
  }

  /** Gives the seat back (the gateway's `leave`): this connection spectates again. */
  leave(): void {
    if (this.seat) this.send({ type: "leave" });
  }

  /** The seated player conceded this game. */
  get isConceded(): boolean {
    return this.conceded;
  }

  onHello(hello: HelloFrame): ClientRequest | null {
    this.hello = hello;
    const params = new URLSearchParams(location.search);
    const request = initialSeatRequest(hello, this.seat, params.get("seat"), params.get("token"));
    this.pending = request !== null;
    this.render();
    return request;
  }

  onJoined(frame: JoinedFrame): void {
    this.seat = { playerId: frame.playerId, playerName: frame.playerName, token: frame.token };
    this.pending = false;
    storeSeat(sessionStore(), this.seat);
    this.render();
    this.changed(this.seat);
  }

  onConceded(): void {
    this.conceded = true;
    this.render();
  }

  onLeft(): void {
    this.seat = null;
    this.conceded = false;
    this.pending = false;
    storeSeat(sessionStore(), null);
    this.render();
    this.changed(null);
  }

  /**
   * A seat request failed (seat-taken, bad-token, ...). A stale stored token is forgotten; if the page asked for a
   * seat with ?seat=, that is tried next (returned as the request to send).
   */
  onError(code: string): ClientRequest | null {
    if (CONCEDE_ERRORS.has(code)) {
      this.concedeBtn.disabled = false;
      return null;
    }
    if (!this.pending) return null;
    this.pending = false;
    let next: ClientRequest | null = null;
    if (code === "bad-token") {
      this.seat = null;
      storeSeat(sessionStore(), null);
      this.changed(null);
      const params = new URLSearchParams(location.search);
      const seatParam = params.get("seat");
      if (seatParam) {
        next = joinRequest(seatParam, params.get("token"));
        this.pending = true;
      }
    }
    this.render();
    return next;
  }

  update(state: StateFrame): void {
    this.players = state.players;
    this.phase = state.phase;
    this.render();
  }

  private render(): void {
    const hello = this.hello;
    if (!hello || !hello.seats) {
      replace(this.el);
      return;
    }
    if (this.seat) {
      const me = this.players.find((p) => p.id === this.seat!.playerId);
      replace(
        this.el,
        h("span", { class: "k" }, "Playing as"),
        h("span", { class: "swatch", style: `background:${playerColour(this.players, this.seat.playerId)}` }),
        h("b", {}, me?.name ?? this.seat.playerName),
        this.conceded ? h("span", { class: "k", title: "You gave up this game" }, "conceded") : concedeShown(this.phase) ? this.concedeBtn : null,
        this.leaveBtn,
      );
      return;
    }
    if (hello.seatTokens) {
      // A campaign bout's seats open only from their own join links: nothing to pick here.
      replace(
        this.el,
        h(
          "span",
          { class: "k", title: "Each fighter's seat opens from the join link the campaign manager gave them" },
          this.pending ? "Joining…" : hello.spectators ? "watching · seats by join link" : "seats by join link",
        ),
      );
      return;
    }
    const open = openSeats(this.players);
    const previous = this.picker.value;
    replace(this.picker, ...open.map((p) => h("option", { value: p.id }, `${p.name}${p.observer ? " (observer)" : ""}`)));
    if (open.some((p) => String(p.id) === previous)) this.picker.value = previous;
    this.joinBtn.disabled = this.pending || open.length === 0;
    this.joinBtn.textContent = this.pending ? "Joining…" : "Play as";
    replace(
      this.el,
      open.length ? this.picker : h("span", { class: "k", title: "Every player is connected" }, "no open seats"),
      hello.seatKey ? this.keyInput : null,
      open.length ? this.joinBtn : null,
    );
  }
}
