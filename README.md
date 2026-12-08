<p align="center">
  <img src="assets/icon.png" alt="VoxyMap Icon" width="160" />
</p>

# VoxyMap

**VoxyMap** is a client-side Minecraft **1.21.1 NeoForge** mod that bridges **Voxy** and **Voxy SeedGen** distant LOD terrain directly into **Xaero's World Map** via **LOD Server Support (LSS)** — both in real time as Voxy SeedGen generates new terrain and via a fast, multi-threaded cached backfill command.

## Features

- **Live Voxy SeedGen Streaming:** Automatically forwards newly generated Voxy SeedGen chunks directly into Xaero's World Map in real time.
- **Multi-Threaded Cached LOD Backfill (`/voxymap fill`):** Scans Voxy's existing LOD database in a region-aligned spiral (up to 512 chunks / 16,384 × 16,384 blocks) with configurable worker threads (1–16) and top-down octree pruning.
- **Smart Skip Tracking & Auto Blank-Chunk Detection:** Remembers already-mapped chunks per world/dimension in `xaero/world-map/.voxymap-cache/` so rejoining or re-running `/voxymap fill` skips mapped chunks in under a second while still automatically filling any blank/missing tiles and upgrading coarse tiles when sharper Voxy detail becomes available.
- **Persistent Singleplayer Map Saves:** Enables Xaero's persistent `.zip` region cache in singleplayer so Voxy-generated map tiles stay saved across rejoins.
- **Vanilla-Style Progress Bar:** Displays live fill percentage, chunk count, chunks/sec, and ETA cleanly on both the HUD and Xaero's World Map screen.
- **Per-World Cache Reset UI:** Built-in Mods → Config screen (`config/voxymap.json`) with a dedicated per-world map cache reset screen so you can clear a single world's Xaero map cache without touching other worlds, waypoints, or Voxy terrain.
- **Stability & Compatibility Fixes:**
  - Fixes Xaero's `OpenGL error: 1281` (`GL_INVALID_VALUE: Invalid texture format`) crash when updating previously compressed cached map textures.
  - Normalizes modded surface rules (Terralith, Regions Unexplored, Biomes We've Gone, Lithostitched) for accurate Voxy SeedGen biome colors.
  - Automatically pinpoints and bypasses drifting compiled density nodes so Voxy SeedGen can keep its fast compiled terrain generator active.

## Gallery

<p align="center">
  <img src="assets/gallery/voxymap_worldmap.png" alt="Full 16,384 x 16,384 Xaero's World Map filled by VoxyMap" width="760" /><br/>
  <em>Full 16,384 × 16,384 block Xaero's World Map filled from Voxy LODs</em>
</p>

<p align="center">
  <img src="assets/gallery/voxymap_settings.png" alt="VoxyMap In-Game Configuration Screen" width="760" /><br/>
  <em>In-game Configuration Screen (Mods → VoxyMap → Config)</em>
</p>

<p align="center">
  <img src="assets/gallery/voxymap_clear_cache.png" alt="VoxyMap Per-World Cache Reset Screen" width="760" /><br/>
  <em>Per-World Map Cache Reset Screen</em>
</p>

## Requirements & Tested Versions

- **Minecraft:** `1.21.1`
- **Mod Loader:** NeoForge `21.1+`
- **Recommended / Tested Companion Mods:**
  - **Voxy** `0.2.16` (via Roxy on NeoForge 1.21.1)
  - **Voxy SeedGen** `0.3.1`
  - **LOD Server Support (LSS)** `0.24.0`
  - **Xaero's World Map** `1.47.0`

## Commands

| Command | Description |
| :--- | :--- |
| `/voxymap fill` | Backfills cached Voxy LODs using the configured default radius, skipping already-mapped chunks. |
| `/voxymap fill <radius>` | Backfills cached Voxy LODs within `<radius>` chunks (`4`–`512`, e.g., `512` = `16,384 × 16,384` blocks). |
| `/voxymap fill [radius] force` | Forces a full rescan of all chunks in radius, ignoring the tracked skip cache. |
| `/voxymap stop` | Stops an active backfill cleanly. |
| `/voxymap reload` | Reloads `config/voxymap.json`. |
| `/voxymap status` | Displays live & cached submission counts, queue backlog, and LSS diagnostics. |

## Configuration

Open **Mods → VoxyMap → Config** in-game (or edit `config/voxymap.json`):

- **Backfill Worker Threads** (`1`–`16`)
- **Auto Fill on World Join** (`ON`/`OFF`) & **Join Auto-Fill Radius** (`8`–`128` chunks)
- **Default Fill Radius** (`16`–`512` chunks) & **Distant Detail Level** (`1×1` through `16×16` Full Horizon)
- **Backfill Queue Limit** & **Live Update Queue Limit**
- **Live Map Updates**, **Fix Modded Biome Colors**, **Fix Fast Terrain Compiler**, **Save Map Across Rejoins**, **Show Progress Bar**, **Skip Already Mapped Chunks**
- **Clear World Map Cache...** (per-world or all-worlds reset from the Title Screen)

## Building from Source

Requires JDK 21 and the NeoForge 1.21.1 + companion mod jars on the compile classpath:

```bash
python build.py
```

The compiled jar is output to `dist/voxymap-neoforge-1.21.1-1.0.0.jar`.

## Downloads & Verification

- **Release JAR:** `dist/voxymap-neoforge-1.21.1-1.0.0.jar`
- **SHA-256:** `11fc508eca84d8a8777d3990eeb54e1acd491b20681b38ef41c8bceff3ad9737`
- **VirusTotal Scan:** [0/64 Clean Report](https://www.virustotal.com/gui/file/11fc508eca84d8a8777d3990eeb54e1acd491b20681b38ef41c8bceff3ad9737)

## License

Licensed under the [MIT License](LICENSE).
