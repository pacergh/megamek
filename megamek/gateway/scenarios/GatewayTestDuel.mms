# Web client tests: two human seats, units already on the map (no deployment step), far apart.
# Faction 1 (Observer) has no units. Red and Blue are open seats for browsers (or Java clients) to take by name.
MMSVersion: 2
name: Gateway Test Duel
description: Rifleman vs Marauder placed in opposite corners, for the web client's seat and command tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Rifleman RFL-3N
        id: 101
        at: [2, 2]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Marauder MAD-3R
        id: 201
        at: [15, 16]
        facing: 0
