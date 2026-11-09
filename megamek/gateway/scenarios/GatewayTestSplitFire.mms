# Web client tests (M1 split fire): Red's Rifleman faces south with two Blue 'Meks ahead (1514, 1313) and one off to
# its right (1210, west of it), all in range. Faction 1 (Observer) has no units. Positions are MegaMek board numbers.
MMSVersion: 2
name: Gateway Test Split Fire
description: Rifleman vs three 'Meks, two ahead and one to the side, for the web client's secondary-target tests.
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
      - fullname: Shadow Hawk SHD-2H
        id: 202
        at: [13, 13]
        facing: 0
      - fullname: Wolverine WVR-6R
        id: 203
        at: [12, 10]
        facing: 1
