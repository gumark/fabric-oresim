# Changelog

All notable changes to **OreSim by gumark** are documented in this file.
The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [1.1.4] — 2026-12-23

### Added
- **Minecraft 26.4.1 support** — builds a 26.4.1 jar alongside 26.1.2, 26.2,
  26.3 and 26.4 using the 26.4 compat/render overlay and Fabric API
  `0.170.1+26.4.1`.
- **GitHub Actions** — the build matrix now includes 26.4.1.

## [1.1.3] — 2026-12-22

### Added
- **Minecraft 26.4 support** — builds a 26.4 jar alongside 26.1.2, 26.2 and
  26.3, with a dedicated compat/render overlay for 26.4's height context, biome
  lookup, screen render hook, level render context and dynamic line pipeline.
- **GitHub Actions CI** — matrix workflow builds and uploads one jar per
  supported Minecraft version.

### Changed
- Updated Fabric Loom to 1.20.2 and the Gradle wrapper to 9.9.4 (required to
  resolve 26.4 metadata).

## [1.1.2] — 2026-11-08

### Fixed
- **26.1.2/26.2 crash when enabling the overlay** — `ScatteredOreFeature`
  (ancient debris) is now accepted alongside `OreFeature` during ore-data
  loading instead of throwing.
- **`/setoresimseed` now refreshes an active overlay** — setting a seed clears
  the old simulation and queues the new one instead of leaving stale boxes on
  screen until a toggle or dimension change.
- **Height gate uses a client-synced heightmap** — 26.x sends only
  `CLIENT` heightmaps; `OCEAN_FLOOR` is `LIVE_WORLD` and forced the client to
  prime a live-world map. The gate now uses `MOTION_BLOCKING_NO_LEAVES`,
  which is synced, available for loaded chunks, and excludes leaves. It is
  still not the exact pre-feature `OCEAN_FLOOR_WG` height.
- **Respawning no longer rebuilds the simulation** — the overlay reloads only
  when the dimension or seed changes, not when the player entity is replaced.
- **Chunk events are level-scoped** — load/unload events from an old level no
  longer add or evict simulation entries for the current level during respawns
  or dimension changes.

### Performance
- **Frustum culling** — simulated chunks outside the camera frustum are skipped
  during rendering.
- **Shared-edge removal** — adjacent same-type boxes no longer draw their
  shared edges, reducing line vertices inside veins.
- **Budgeted chunk sweep** — at most three chunks are simulated per client
  tick, avoiding a large one-frame stall when activating the overlay or
  changing seeds.
- **Cached ore registries** — the biome-to-ore registry is built once per
  dimension and reused across respawns and seed changes.
- **Cached biome lookups** — biome resolution is cached per 4×4×4 section
  within a chunk instead of querying it for every placement.
- **Less allocation churn** — per-vein scratch buffers are reused, positions go
  directly into flat per-type arrays, and the quadratic `PackedPositions`
  dedupe was replaced with sort-and-dedupe. The per-frame toggle snapshot is
  also reused.
- **Configurable range** — `/oresimrange <1-16>` changes the simulation radius
  for the session (default 5 chunks).

## [1.1.1] — 2026-11-02

### Fixed
- **Overlay no longer disappears with malilib installed** — the boxes are drawn
  through the mod's own depth-independent line pipeline instead of vanilla's
  always-on-top gizmo pass. That pass is what malilib's world-last overlay
  support takes over, and taking it over left the overlay rendering nothing.

## [1.1.0] — 2026-10-09

Minecraft versions: **26.3**, **26.2**, **26.1.2** (Fabric)

Java: 25+

### Added
- **Per-server seed memory** — seeds set with `/setoresimseed <seed>` are
  remembered per server address in `config/oresim-server-seeds.json`.
  Rejoining the same server restores the seed automatically (announced in
  chat); setting it twice is unnecessary. The seed is persisted on
  disconnect and dropped from the session, so it can never carry over to a
  different server. Singleplayer worlds are unaffected — the real seed is
  still read from the world itself.

### Performance
- **Render-path overhaul** — simulated ore positions are bucketed per ore
  type into flat packed-position arrays at simulation time, so each frame
  only walks plain arrays: no per-ore map entries, EnumSet lookups, or
  style allocations (`GizmoStyle` objects are built once at startup).
  Toggles are snapshotted once per frame, disabled types skip their whole
  group, and empty chunks early-out on a cached box count.
- **Fewer duplicate boxes** — overlapping veins from same-type ore
  placements (e.g. the three iron placements) are deduplicated, trimming
  total box count.
- **Simulation micro-cut** — the per-biome ore fallback no longer streams
  the ore map on every placement attempt (a path hit thousands of times
  per chunk).
- **Simulation lag cuts** — simulation bounded to the rendered 5-chunk
  diamond; removed the 3×3-neighbor full biome-palette rescan; chunks are
  evicted from the cache on unload; unsimulated in-range chunks are swept
  when the player crosses a chunk boundary; per-dimension ore list built
  once per reload; per-type gizmo styles cached.

### Fixed
- `/oresim` GUI no longer closes itself immediately (the screen is opened
  on the next tick instead of inside the chat submit path).
- Startup crash from the mixin config listing mixins that did not exist
  for the target Minecraft generation (per-generation mixin lists).

### Changed
- Fluid/water-lava overlay removed entirely — it was the main lag source
  and is not seed-predictable anyway.
- Overlay renders purely from the world seed: every simulated ore is drawn
  through walls even if the real block is visible, and the client world is
  never consulted, so anti-xray fake blocks can neither suppress nor fake
  boxes. (Earlier the overlay tried to hide ores already visible to the
  player; that behavior was replaced.)
- Jars are named with the mod and Minecraft versions, e.g.
  `oresim-by-gumark-1.1.0-mc26.3.jar`.
- Build is parameterized per Minecraft target
  (`gradle build -Pmc=26.2 -Pfapi=0.161.0+26.2`), with a compat layer
  covering the 26.3 and 26.2/26.1.2 API generations; sources and mixin
  configs are split per generation.
- Multi-version support: 26.2 and 26.1.2 jars ship alongside 26.3.

## [1.0.0] — 2026-10-01

Minecraft version: **26.3** (Fabric)

### Added
- Seed-based ore prediction: simulates vanilla ore decoration per chunk
  from the world seed and renders the results as boxes through walls.
- `X` key toggle for the overlay.
- `/setoresimseed <seed>` to set the world seed on multiplayer servers
  (vanilla seed parsing: numeric literal or text hashed like the vanilla
  world-creation field).
- `/oresim` GUI with per-ore-type toggles (coal, iron, gold, redstone,
  diamond, lapis, copper, emerald, quartz, ancient debris).
- Ported the OreSim module from meteor-rejects to a standalone Fabric mod
  for Minecraft 26.3.
