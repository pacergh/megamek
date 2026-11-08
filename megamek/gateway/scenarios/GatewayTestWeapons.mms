# Web client tests (protocol 0.8): weapon modes, ammo switching and unjamming. Units 4 hexes apart, facing each other.
# Red's Rifleman RFL-8D carries two Rotary AC/5s (rate-of-fire modes; a jammed RAC can be unjammed); Blue's Enforcer
# ENF-5D an LB 10-X AC with standard and cluster ammo. Faction 1 (Observer) has no units.
MMSVersion: 2
name: Gateway Test Weapons
description: Rifleman vs Enforcer at short range, for the web client's weapon mode, ammo and unjam tests.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Rifleman RFL-8D
        id: 101
        at: [15, 10]
        facing: 3

  - name: Blue Team
    units:
      - fullname: Enforcer ENF-5D
        id: 201
        at: [15, 14]
        facing: 0
