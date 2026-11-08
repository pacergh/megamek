# Web client tests: two human seats, units on clear ground 4 hexes apart and facing each other (in weapon range).
# Faction 1 (Observer) has no units. Positions are MegaMek board numbers (1-based): 1510 and 1514.
MMSVersion: 2
name: Gateway Test Close Duel
description: Rifleman vs Marauder facing each other at short range, for the web client's command tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Rifleman RFL-3N
        id: 101
        at: [15, 10]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Marauder MAD-3R
        id: 201
        at: [15, 14]
        facing: 0
