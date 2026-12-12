# Roadmap

## Done

- 1.0: the original game on Android phones with direct touch (tap, hold, drag, two-finger pan and pinch).
- 1.0.1: all 29 campaign missions unlocked out of the box.
- 1.0.2: sound effects and voices verified on physical phones; Android 10 (API 29) immersive UI, nonblocking audio wakeup, startup diagnostics, pack/tar hardening, and lower match RSS (`MALLOC_ARENA_MAX=2`, plus `LP_NUM_THREADS=2` on <= 4.5 GiB phones).

## Next

- The game's music, once Wine's DirectMusic stops crashing under Box64.
- Lower memory use, for headroom on 4 GB phones.

## Later: play with PC players

Phone players should find PC players of the [browser version](https://empire-earth.pages.dev) in the same
multiplayer lobbies: host or join a room on the phone, then play the match together. Today the app is single player
only (the game's own online screen freezes under the app).

The lobby and relay service is operated separately and is not part of this repository. This repository stays the
open-source single-player app; multiplayer support here would be the app's side of that connection.
