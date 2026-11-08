# Web client tests (protocol 0.8): club and push attacks. The Hatchetman (hatchet) and the Marauder adjacent and face
# to face. Faction 1 (Observer) has no units.
MMSVersion: 2
name: Gateway Test Club
description: Hatchetman and Marauder face to face, for the web client's club and push tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Hatchetman HCT-3F
        id: 101
        at: [15, 10]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Marauder MAD-3R
        id: 201
        at: [15, 11]
        facing: 0
