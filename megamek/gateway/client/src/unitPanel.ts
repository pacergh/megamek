// MegaMek spectator client - unit list and unit detail panels. GPLv3, part of MegaMek.
import { playerColour } from "./colours";
import { h, replace } from "./dom";
import { hexLabel } from "./hex";
import type { AttackView, StateFrame, UnitView } from "./protocol";
import { critChips } from "./readout/alerts";
import { heatGauge } from "./readout/heat";
import { unitCombatSection } from "./readout/combat";
import { locationReadout } from "./readout/locations";
import { HEAT_COLOURS, facingName, fraction, heatBand, isActive, isEjectedCrew, statusFlags } from "./units";

export class UnitPanel {
  readonly listSection: HTMLElement;
  readonly detailSection: HTMLElement;
  private readonly list = h("ul", { class: "unit-list" });
  private readonly rows = new Map<number, HTMLLIElement>();
  private readonly count = h("span");
  private readonly detail = h("div", { class: "detail" });
  private state: StateFrame | null = null;
  private selectedId: number | null = null;

  constructor(private readonly onSelect: (id: number | null) => void) {
    this.listSection = h("section", { class: "panel" }, h("h2", {}, "Units", this.count), this.list);
    this.detailSection = h("section", { class: "panel" }, h("h2", {}, "Selected unit"), this.detail);
    this.list.addEventListener("click", (e) => {
      const li = (e.target as HTMLElement).closest("li[data-id]");
      if (li) this.onSelect(Number(li.getAttribute("data-id")));
    });
    this.renderDetail();
  }

  get selected(): number | null {
    return this.selectedId;
  }

  select(id: number | null): void {
    this.selectedId = id;
    this.render();
  }

  update(state: StateFrame): void {
    this.state = state;
    this.render();
  }

  private render(): void {
    this.renderList();
    this.renderDetail();
  }

  private renderList(): void {
    const state = this.state;
    if (!state) return;
    const live = state.units.filter(isActive).length;
    this.count.textContent = `${live} active / ${state.units.length}`;
    // Update rows in place, keyed by unit id: rebuilding them every frame would swallow clicks whose mousedown and
    // mouseup straddle a frame, and reset hover state.
    const seen = new Set<number>();
    state.units.forEach((u, index) => {
      seen.add(u.id);
      let li = this.rows.get(u.id);
      if (!li) {
        li = h("li", { "data-id": u.id }, h("span", { class: "swatch" }), h("span", { class: "nm" }), h("span", { class: "mini" }));
        this.rows.set(u.id, li);
      }
      const gone = !isActive(u);
      const mini = u.removed
        ? "out"
        : u.destroyed
          ? "destroyed"
          : isEjectedCrew(u)
            ? "ejected"
            : `A${u.armorRemaining}/${u.armorMax}${u.heat ? ` H${u.heat}` : ""}${u.crits?.length ? ` ⚠${u.crits.length}` : ""}`;
      li.className = [gone ? "gone" : "", u.id === this.selectedId ? "selected" : ""].join(" ").trim();
      li.title = `#${u.id} ${u.name} (${u.owner ?? "?"})`;
      const [swatch, name, small] = li.children as unknown as [HTMLElement, HTMLElement, HTMLElement];
      swatch.style.background = playerColour(state.players, u.ownerId);
      if (name.textContent !== u.name) name.textContent = u.name;
      if (small.textContent !== mini) small.textContent = mini;
      if (this.list.children[index] !== li) this.list.insertBefore(li, this.list.children[index] ?? null);
    });
    for (const [id, li] of this.rows) {
      if (!seen.has(id)) {
        li.remove();
        this.rows.delete(id);
      }
    }
  }

  private renderDetail(): void {
    const state = this.state;
    const unit = state?.units.find((u) => u.id === this.selectedId);
    if (!state || !unit) {
      replace(
        this.detail,
        h("div", { class: "hint" }, this.selectedId !== null ? "That unit is no longer in the game state." : "Click a unit on the board or in the list."),
      );
      return;
    }
    replace(this.detail, ...unitDetail(unit, state));
  }
}

function bar(current: number, max: number, cls = ""): HTMLElement | string {
  if (max <= 0) return "—";
  const f = fraction(current, max);
  return h(
    "div",
    { class: `bar ${cls}`.trim(), role: "meter", "aria-valuenow": current, "aria-valuemax": max },
    h("span", { style: `width:${(f * 100).toFixed(1)}%;${cls ? "" : `background:${f > 0.66 ? "#6cc070" : f > 0.33 ? "#e0b34a" : "#e2604f"}`}` }),
    h("em", {}, `${current} / ${max}`),
  );
}

function hitBoxes(hits: number): HTMLElement {
  // MegaMek pilots take up to 6 hits; the 6th kills.
  const boxes = Array.from({ length: 6 }, (_, i) =>
    h("span", {
      style: `display:inline-block;width:10px;height:10px;margin-right:2px;border:1px solid #8b96a2;border-radius:2px;${i < hits ? "background:#e2604f;border-color:#e2604f" : ""}`,
    }),
  );
  return h("span", { title: `${hits} hit(s)` }, ...boxes);
}

function unitDetail(u: UnitView, state: StateFrame): Node[] {
  const owner = state.players.find((p) => p.id === u.ownerId);
  const band = heatBand(u.heat);
  const pos = u.pos
    ? `${hexLabel(u.pos.x, u.pos.y)}  (${u.pos.x},${u.pos.y}) · facing ${facingName(u.facing)}${
        u.secondaryFacing !== u.facing ? `, torso ${facingName(u.secondaryFacing)}` : ""
      }`
    : u.removed
      ? "left the game"
      : "off board";
  const pilot = u.pilot;
  return [
    h("div", { class: "title" }, `${u.chassis} ${u.model}`.trim() || u.name),
    h(
      "div",
      { class: "sub" },
      h("span", { class: "swatch", style: `background:${playerColour(state.players, u.ownerId)}` }),
      `${u.owner ?? owner?.name ?? "?"} · ${u.unitType} · ${formatTons(u.tonnage)} · #${u.id}`,
    ),
    h(
      "dl",
      {},
      h("dt", {}, "Position"),
      h("dd", {}, pos),
      h("dt", {}, "Elevation"),
      h("dd", {}, String(u.elevation)),
      h("dt", {}, "Armor"),
      h("dd", {}, bar(u.armorRemaining, u.armorMax)),
      h("dt", {}, "Internal"),
      h("dd", {}, bar(u.internalRemaining, u.internalMax, "is")),
      h("dt", {}, "Heat"),
      h("dd", { style: `color:${HEAT_COLOURS[band]};font-weight:600` }, String(u.heat)),
      h("dt", {}, "Move (MP)"),
      h("dd", {}, `walk ${u.move.walk} · run ${u.move.run} · jump ${u.move.jump}`),
      h("dt", {}, "Pilot"),
      h("dd", {}, pilot ? pilot.name : "—"),
      h("dt", {}, "Gunnery/Pilot"),
      h("dd", {}, pilot ? `${pilot.gunnery} / ${pilot.piloting}` : "—"),
      h("dt", {}, "Pilot hits"),
      h("dd", {}, pilot ? hitBoxes(pilot.hits) : "—"),
    ),
    h("div", { class: "flags" }, ...statusFlags(u).map((f) => h("span", { class: `flag ${f.tone}`.trim() }, f.label))),
    ...unitCombatSection(state, u.id),
    ...critSection(u),
    ...heatSection(u),
    ...dollSection(u),
    ...attackList(u, state),
  ];
}

/** Lasting critical damage as chips (0.8 gateways). */
function critSection(u: UnitView): Node[] {
  const chips = critChips(u);
  return chips ? [h("div", { class: "attacks-title" }, "Critical damage"), chips] : [];
}

/** The heat gauge against the heat scale, for units that track heat (0.8 gateways). */
function heatSection(u: UnitView): Node[] {
  const gauge = heatGauge(u);
  return gauge ? [h("div", { class: "attacks-title" }, "Heat"), gauge] : [];
}

/** Armor and structure per location (0.8 gateways), with a key to the numbers. */
function dollSection(u: UnitView): Node[] {
  const doll = locationReadout(u);
  if (!doll) return [];
  return [
    h("div", { class: "attacks-title" }, "Armor by location"),
    doll,
    h("div", { class: "doll-key" }, "armor · r rear · structure; green intact → red structure hit"),
  ];
}

/** This round's attacks by and on the unit, as the engine reported them. */
function attackList(u: UnitView, state: StateFrame): Node[] {
  const mine = state.attacks.filter((a) => a.attackerId === u.id || a.targetId === u.id);
  if (!mine.length) return [];
  const name = (id: number | null, fallback: string | null) =>
    (id !== null ? state.units.find((x) => x.id === id)?.name : undefined) ?? fallback ?? "?";
  return [
    h("div", { class: "attacks-title" }, `Attacks, round ${state.round}`),
    h(
      "ul",
      { class: "attacks" },
      ...mine.map((a) => {
        const out = a.attackerId === u.id;
        return h(
          "li",
          { class: a.hit === true ? "hit" : a.hit === false ? "miss" : "" },
          h("span", { class: "dir" }, out ? "→" : "←"),
          `${out ? name(a.targetId, a.target) : name(a.attackerId, null)} · ${a.weapon ?? "?"}`,
          h("span", { class: "res" }, attackResult(a)),
        );
      }),
    ),
  ];
}

export function attackResult(a: AttackView): string {
  const roll = a.toHit !== null || a.roll !== null ? ` ${a.roll ?? "?"} vs ${a.toHit ?? "?"}` : "";
  if (a.hit === true) return `hit${roll}${a.damage ? ` · ${a.damage} ${a.locations.join("/")}`.trimEnd() : ""}`;
  if (a.hit === false) return `miss${roll}`;
  return `?${roll}`;
}

function formatTons(t: number): string {
  return `${Number.isInteger(t) ? t : t.toFixed(1)} t`;
}
