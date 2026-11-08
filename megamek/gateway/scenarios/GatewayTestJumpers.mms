# Web client tests (protocol 0.8): charge and death from above. Two jump-capable 'Meks 3 hexes apart (within the
# Shadow Hawk's 3 jump MP), facing each other. Faction 1 (Observer) has no units.
MMSVersion: 2
name: Gateway Test Jumpers
description: Wolverine vs Shadow Hawk at short range, for the web client's charge and death-from-above tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Wolverine WVR-6R
        id: 101
        at: [15, 10]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Shadow Hawk SHD-2H
        id: 201
        at: [15, 13]
        facing: 0
