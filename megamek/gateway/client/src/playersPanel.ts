// MegaMek spectator client - player list. GPLv3, part of MegaMek.
import { playerColour } from "./colours";
import { h, replace } from "./dom";
import type { StateFrame } from "./protocol";
import { TURN_PHASES } from "./play/orders";
import { isActive } from "./units";

export class PlayersPanel {
  readonly section: HTMLElement;
  private readonly list = h("ul", { class: "players" });

  constructor() {
    this.section = h("section", { class: "panel" }, h("h2", {}, "Players"), this.list);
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
        units.length ? h("span", { class: "units" }, `${alive}/${units.length} units`) : null,
      );
    });
    if (!rows.length) rows.push(h("li", { class: "hint" }, "No players yet."));
    replace(this.list, ...rows);
  }
}
