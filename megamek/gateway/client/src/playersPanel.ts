// MegaMek spectator client - player list. GPLv3, part of MegaMek.
import { playerColour } from "./colours";
import { h, replace } from "./dom";
import type { StateFrame } from "./protocol";
import { TURN_PHASES } from "./play/orders";
import { initiativeOf } from "./readout/turns";
import { isActive } from "./units";

export class PlayersPanel {
  readonly section: HTMLElement;
  private readonly list = h("ul", { class: "players" });
  private readonly order = h("div", { class: "turn-order", hidden: true });

  constructor() {
    this.section = h("section", { class: "panel" }, h("h2", {}, "Players"), this.list, this.order);
  }

  update(state: StateFrame): void {
    // The engine leaves the last turn set through report phases; only mark the acting player during turn phases.
    const actingId = TURN_PHASES.has(state.phase) ? state.activePlayerId : undefined;
    const rows = state.players.map((p) => {
      const units = state.units.filter((u) => u.ownerId === p.id);
      const alive = units.filter(isActive).length;
      return h(
        "li",
        { class: p.id === actingId ? "active" : undefined, title: `Player #${p.id}, team ${p.team}, colour ${p.colour}` },
        h("span", { class: "swatch", style: `background:${playerColour(state.players, p.id)}` }),
        h("span", {}, p.name),
        h("span", { class: "tag" }, `T${p.team}`),
        p.bot ? h("span", { class: "tag" }, "bot") : null,
        p.observer ? h("span", { class: "tag" }, "observer") : null,
        initiativeTag(state, p.id),
        units.length ? h("span", { class: "units" }, `${alive}/${units.length} units`) : null,
      );
    });
    if (!rows.length) rows.push(h("li", { class: "hint" }, "No players yet."));
    replace(this.list, ...rows);
    this.renderOrder(state);
  }

  /** The phase's turns as owner-coloured chips: played ones dimmed, the current one ringed (0.8 gateways). */
  private renderOrder(state: StateFrame): void {
    const turns = state.turns ?? [];
    const index = state.turnIndex;
    this.order.hidden = !turns.length || index === undefined || !TURN_PHASES.has(state.phase);
    if (this.order.hidden) return;
    replace(
      this.order,
      h("span", { class: "k" }, "Turn order"),
      ...turns.map((t, i) => {
        const name = state.players.find((p) => p.id === t.playerId)?.name ?? `#${t.playerId}`;
        const unit = t.unitId !== null ? state.units.find((u) => u.id === t.unitId)?.name : undefined;
        return h("span", {
          class: `turn-chip${i < index! ? " played" : ""}${i === index ? " current" : ""}`,
          style: `background:${playerColour(state.players, t.playerId)}`,
          title: `${i + 1}. ${name}${unit ? ` · ${unit}` : ""}${i === index ? " (now)" : i < index! ? " (done)" : ""}`,
        });
      }),
    );
  }
}

/** "init 11" (and "won" for the winner), with the engine's full roll text on hover. */
function initiativeTag(state: StateFrame, playerId: number): HTMLElement | null {
  const init = initiativeOf(state, playerId);
  if (!init) return null;
  const roll = init.rolls[0] ?? "?";
  return h(
    "span",
    { class: `tag${init.rank === 1 ? " won" : ""}`, title: `Initiative ${init.text}${init.rank === 1 ? " — won" : ""}` },
    `init ${roll}${init.rank === 1 ? " ★" : ""}`,
  );
}
