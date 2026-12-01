# spark for GT New Horizons

A performance profiler for Minecraft **1.7.10** (Forge), maintained for [GT New Horizons](https://github.com/GTNewHorizons).
It is a fork of [lucko/spark](https://github.com/lucko/spark) that keeps only the Forge 1.7.10 platform.

Reports open on [spark.lucko.me](https://spark.lucko.me), the upstream viewer. This fork keeps upstream's upload format,
so profiles, heap summaries and health reports read there exactly like upstream ones.

## What it does

- **CPU profiler**: finds what causes lag (low TPS, long ticks, client stutter) and uploads an interactive call tree.
- **Memory**: heap summaries (instance counts and sizes per class), full heap dumps, GC monitoring.
- **Health reports**: TPS, MSPT, CPU, memory, disk, network, plus graphs of the last hour (TPS, MSPT, CPU, memory,
  allocation rate, players, entities, tile entities, chunks, ping). `/spark health dashboard` opens a live dashboard.

### Profiler engines

- **async** ([async-profiler](https://github.com/async-profiler/async-profiler) 4.6): Linux and macOS. Lowest overhead,
  and the only engine for `--alloc` (allocations) and `--lock` (lock contention).
- **Java**: everywhere else (Windows), or with `--force-java-sampler`.

### GTNH-specific changes

- **Mod attribution**: every class in a profile is mapped to the mod it came from, using the jar it was loaded from.
  Jars holding several mods (GT5-Unofficial) are split by package, and coremods without a mod container are named
  after their jar. Methods merged into vanilla or other mods' classes by a mixin are credited to the mixin's mod.
- **Mod list**: reports include the loaded mods. Minecraft, FML, Forge and MCP are flagged built-in, so the viewer
  hides them by default.
- **World stats** include tile entity counts.
- **Mod id** is `sparkNH` (upstream: `spark`). Commands, permissions and the `config/spark/` folder are unchanged.
- The background profiler starts again when any profiler you started ends: stopped, timed out or cancelled
  (upstream: only after `profiler stop`). Cancelling the background profiler itself still turns it off.
- Slow `/spark` commands only start logging "might be stuck" warnings after 30 seconds.
- `/spark health` prints in chat as before; the live dashboard needs `/spark health dashboard` and can be closed with
  `/spark health stop` (upstream opens it on bare `/spark health`).

## Commands

Server: `/spark`. Client-side (single player or any server): `/sparkc`.
On a server, commands need op (or being the host of a LAN or single-player world).

| Command | What it does |
|---|---|
| `/spark profiler start` | Start profiling. Useful flags: `--timeout <seconds>`, `--thread *`, `--only-ticks-over <ms>`, `--alloc`, `--lock`, `--force-java-sampler` |
| `/spark profiler stop` | Stop and upload; prints the viewer link |
| `/spark profiler open` | Open the running profile live in the viewer |
| `/spark profiler info` / `cancel` | Status of the running profile / stop without uploading |
| `/spark health` | Print a health report in chat (`--memory`, `--network` for more); `upload` gives a static link, `dashboard` a live one that updates while its page is open, `stop` closes live ones |
| `/spark tps`, `/spark ping` | Quick TPS / CPU and player ping summaries |
| `/spark tickmonitor` | Report ticks longer than a threshold |
| `/spark heapsummary`, `/spark heapdump` | Upload a heap summary / write an HPROF heap dump |
| `/spark gc`, `/spark gcmonitor` | GC statistics / report each garbage collection |
| `/spark activity` | Recent spark activity (uploads, dumps) |

Upstream's [documentation](https://spark.lucko.me/docs) covers every command and flag in detail.

spark keeps its files in `config/spark/`: `config.json` (optional settings), the activity log, temporary files,
heap dumps and profiles saved with `--save-to-file`. On startup, `config.json` and the activity log left directly in
`config/` by older versions are moved there, and the old `config/tmp` folders are cleared of spark's files. Heap dumps
and saved profiles from older versions stay where they are.

## Development

Built with the [GTNH buildscript](https://github.com/GTNewHorizons/GTNHGradle):

```
./gradlew build        # mod jar in build/libs, runs the tests
./gradlew runClient    # or runServer
```

Things worth knowing before changing code:

- **Upload format**: `ViewerFormatCompatibilityTest` checks our `.proto` files and real payloads against a pinned copy
  of the viewer's schema in `src/viewerProto/` (see the comment in `build.gradle.kts`). New fields on viewer messages
  must use numbers from 1000 up. When the viewer changes, refresh that copy from
  [lucko/spark-viewer](https://github.com/lucko/spark-viewer) and follow what the test reports.
- **Upstream sync**: `src/main/java/me/lucko/spark/{api,common}` is upstream's `spark-api`/`spark-common` with a few
  GTNH changes. Upstream commits can be applied with
  `git format-patch -1 <sha> --stdout -- spark-common spark-api | git apply -p2 --3way` (with `upstream` pointing at lucko/spark).
- **Shading**: dependencies are relocated under `me.lucko.spark.lib` exactly like upstream (`addon.gradle`). The bundled
  async-profiler natives (`src/main/resources/spark-native`) are upstream's builds and rely on that relocation.

## License

spark is released under the GNU GPLv3, see [`LICENSE.txt`](LICENSE.txt).
The API (`me.lucko.spark.api`) is released under the MIT license, see [`LICENSE-API.txt`](LICENSE-API.txt).

spark is made by [lucko](https://github.com/lucko) and contributors, and is itself a fork of
[WarmRoast](https://github.com/sk89q/WarmRoast) by sk89q (also GPLv3).
