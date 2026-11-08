// MegaMek spectator client - unit helpers shared by the board layer and the side panels. GPLv3, part of MegaMek.
import type { UnitView } from "./protocol";

export const FACING_NAMES = ["N", "NE", "SE", "S", "SW", "NW"] as const;

export function facingName(facing: number): string {
  return FACING_NAMES[((facing % 6) + 6) % 6]!;
}

/**
 * Ejected crews arrive as Infantry-type units whose chassis is one of EjectedCrew's names (PILOT_EJECT_NAME,
 * MW_EJECT_NAME, VEE_EJECT_NAME, SPACE_EJECT_NAME); the model is the crew's name.
 */
export function isEjectedCrew(unit: UnitView): boolean {
  return (
    unit.unitType === "Infantry" &&
    (["Pilot", "MekWarrior", "Vehicle Crew"].includes(unit.chassis) || unit.chassis.startsWith("Spacecraft Crew from"))
  );
}

/** Short glyph for the token centre, from UnitType names (UnitType.java). */
export function unitGlyph(unit: UnitView): string {
  if (isEjectedCrew(unit)) return "EJ";
  switch (unit.unitType) {
    case "Mek":
      return "M";
    case "Tank":
      return "T";
    case "BattleArmor":
      return "BA";
    case "Infantry":
      return "I";
    case "ProtoMek":
      return "P";
    case "VTOL":
      return "V";
    case "Naval":
      return "N";
    case "Gun Emplacement":
      return "GE";
    case "Conventional Fighter":
    case "AeroSpaceFighter":
    case "Aero":
      return "F";
    case "Small Craft":
    case "Dropship":
      return "DS";
    case "Jumpship":
    case "Warship":
    case "Space Station":
      return "JS";
    case "Mobile Structure":
    case "Advanced Building":
      return "B";
    default:
      return unit.unitType.slice(0, 2).toUpperCase() || "?";
  }
}

/** True while the unit is still a combatant on the map. */
export function isActive(unit: UnitView): boolean {
  return !unit.removed && !unit.destroyed && unit.pos !== null;
}

export function fraction(current: number, max: number): number {
  return max > 0 ? Math.max(0, Math.min(1, current / max)) : 0;
}

/** Green -> amber -> red for a remaining fraction. */
export function healthColour(f: number): string {
  if (f > 0.66) return "#6cc070";
  if (f > 0.33) return "#e0b34a";
  return "#e2604f";
}

/** Heat band for colouring: 0 cool, 1 warm (≥5), 2 hot (≥10), 3 dangerous (≥15). Mek heat scale tops out at 30. */
export function heatBand(heat: number): 0 | 1 | 2 | 3 {
  if (heat >= 15) return 3;
  if (heat >= 10) return 2;
  if (heat >= 5) return 1;
  return 0;
}

export const HEAT_COLOURS = ["#dce2e8", "#e0b34a", "#f08a3c", "#e2604f"] as const;

/** Status flags for the detail panel and token decorations, most severe first. */
export function statusFlags(unit: UnitView): { label: string; tone: "bad" | "warn" | "good" | "" }[] {
  const flags: { label: string; tone: "bad" | "warn" | "good" | "" }[] = [];
  if (unit.destroyed) flags.push({ label: "destroyed", tone: "bad" });
  else if (unit.doomed) flags.push({ label: "doomed", tone: "bad" });
  if (unit.removed) flags.push({ label: "out of game", tone: "bad" });
  if (unit.pilot?.dead) flags.push({ label: "pilot dead", tone: "bad" });
  else if (unit.pilot?.unconscious) flags.push({ label: "pilot unconscious", tone: "warn" });
  if (unit.shutdown) flags.push({ label: "shutdown", tone: "warn" });
  if (unit.prone) flags.push({ label: "prone", tone: "warn" });
  if (unit.hullDown) flags.push({ label: "hull down", tone: "" });
  if (!unit.deployed && !unit.removed) flags.push({ label: "not deployed", tone: "" });
  if (unit.done && !unit.removed && !unit.destroyed) flags.push({ label: "done this phase", tone: "" });
  if (!flags.length) flags.push({ label: "operational", tone: "good" });
  return flags;
}
