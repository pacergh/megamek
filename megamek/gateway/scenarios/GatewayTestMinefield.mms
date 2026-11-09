# Web client tests (M2 minefields): Red's Rifleman faces south with a Blue minefield in the hex in front of it (1511),
# Red's foot platoon stands in a Red minefield (1006), and Red has a conventional and a vibrabomb minefield to lay in
# the minefield deployment phase. Blue's Marauder is further south. Faction 1 (Observer) has no units. Positions are
# MegaMek board numbers. The minefields: block is the gateway's (MMS v2 has no minefields yet, see ScenarioMinefields).
MMSVersion: 2
name: Gateway Test Minefield
description: Rifleman and foot platoon vs Marauder with seeded minefields, for the web client's minefield tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Rifleman RFL-3N
        id: 101
        at: [15, 10]
        facing: 3
      - fullname: Foot Platoon (Rifle Light)
        id: 102
        at: [10, 6]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Marauder MAD-3R
        id: 201
        at: [15, 15]
        facing: 0

minefields:
  - faction: Red Team
    toLay: { conventional: 1, vibrabomb: 1 }
    laid:
      - { type: conventional, at: [10, 6], density: 10 }
  - faction: Blue Team
    laid:
      - { type: conventional, at: [15, 11], density: 30 }
