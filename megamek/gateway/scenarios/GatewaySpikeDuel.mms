# Web gateway spike: a small self-playing duel for the spectator feed.
# Faction 1 (Observer) has no units: with --bots it is taken by the headless watcher.
# Every other faction is played by Princess with --bots, or is an open seat for a Java client without it.
MMSVersion: 2
name: Gateway Spike Duel
description: Rifleman vs Marauder on a small grassland map, for the web gateway spectator spike.
map: AGoAC Maps/16x17 Grassland 2.board

factions:
  - name: Observer

  - name: Red Team
    units:
      - fullname: Rifleman RFL-3N
        id: 101
    deploy: N

  - name: Blue Team
    units:
      - fullname: Marauder MAD-3R
        id: 201
    deploy: S
