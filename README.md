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

What reports show:

- **Mod attribution**: every class in a profile is mapped to the mod it came from, using the jar it was loaded from.
  Jars holding several mods (GT5-Unofficial) are split by package, and coremods without a mod container are named
  after their jar. Methods merged into vanilla or other mods' classes by a mixin are credited to the mixin's mod.
- **Mod list**: reports include the loaded mods. Minecraft, FML, Forge and MCP are flagged built-in, so the viewer
  hides them by default.
- **World stats** include tile entity counts.
- **Tile entities by type and chunk**: reports list the tile entity types with the most ticking ones (GregTech
  machines and pipes by machine, like `gregtech:multimachine.blastfurnace`) and the 32 chunks with the most. A few KB
  usually, 30 KB at most; spark.lucko.me doesn't show them, [SparkNH-Reader](https://github.com/GTNewHorizons/SparkNH-Reader) does.
- **Leaked tile entities and worlds**: heap summaries also count what the loaded worlds hold by class (tile
  entities, entities, chunks, worlds; registered tile entity and entity classes with 0 too), so the reader can flag
  classes with far more objects in memory than the worlds hold: ones that unloaded but are still referenced. Server
  only, and clients on a remote server.
- **Chunk load churn**: profiles count chunk loads per chunk and list the chunks loaded 4 times or more (machines or
  cables reaching into unloaded chunks), with what loaded them (the first method outside Minecraft's and Forge's chunk
  code, found from at most 100 stack walks a second), and with what queued their unloads (a world save, the last
  player leaving, a mod), sampled the same way through a wrapper around each world's unload queue (vanilla's,
  Hodgepodge's or Thermos's). Server worlds only; the reader shows them too. Counts start over every hour of a long
  profile (like the background profiler's), so they cover the last one to two hours.
- **Slow ticks**: profiles keep the 500 slowest ticks of 50 ms or more, when each ran and how long garbage collection
  paused the game during it, plus counts of all slow ticks by length, over the hour of history the profile keeps.
  On a server each listed tick also says what it did, measured rather than sampled: the time its slowest worlds took
  (Forge's per-world tick times of the worlds that ticked, up to 3, the rest summed; worlds of the same name, like
  Bukkit's, say their dimension), the chunks it loaded and in which world, and whether the world save ran in it (every
  900 ticks, or as often as a Bukkit hybrid like Thermos is set to). Read only when a tick is slow. A few KB, under
  24 KB at most; the reader shows them.
  The 20 slowest ticks of 100 ms or more also get their own call tree of the ticking thread, from the samples the
  profiler takes anyway (the profile's trees are per minute, so they can't tell what one tick did): the first 2500
  samples of the tick (10 s at the default interval), calls with under 1% of them left out, at most 1000 calls a tree;
  usually under 100 KB in all, more with very long frame names. With async-profiler a running profile's last minute
  has no trees yet: its samples come when the minute ends.


- **Forced chunks**: world stats count Forge chunk loading tickets and the chunks they force, by mod and world (how
  many tickets are for players or on entities; player names aren't sent), with up to 1024 chunk coordinates.
- **Pack version**: the platform shows as "Forge (GTNH <version>)" on spark.lucko.me too, with the version NH Coremod
  puts in the window title (`config/DreamCoreMod.properties`; it can lag behind after updating a pack in place).
  Without NH Coremod it stays "Forge".

How it behaves:

- **Mod id** is `sparkNH` (upstream: `spark`). Commands, permissions and the `config/spark/` folder are unchanged.
  Worlds last opened with the old id log "saved with mod spark which appears to be missing" once; it's harmless.
- `/spark health` prints in chat as before; the live dashboard needs `/spark health dashboard` and can be closed with
  `/spark health stop` (upstream opens it on bare `/spark health`).
- The background profiler starts again when any profiler you started ends: stopped, timed out or cancelled
  (upstream: only after `profiler stop`). Cancelling the background profiler itself still turns it off.
- `/sparkc`: a timed profile that ends after you left the world still uploads. Its link goes to the game log and to
  the chat history you see when you join a world again.
- In single player, `/spark` and `/sparkc` share one activity log instead of overwriting each other's entries.
- Viewers trusted with `/spark profiler trust-viewer` stay trusted after a restart.
- **Lighter Java engine on Java 21+**: sampling the server thread (the background profiler, and profiles without
  `--thread`) no longer stops every thread in the game 100 times a second, and each sample is about 4x cheaper.
  These profiles leave out the JVM's hidden frames, like the generated lambda classes.
- Slow `/spark` commands only start logging "might be stuck" warnings after 30 seconds.
- Runs on Java 8 as well as modern Java (GTNH's lwjgl3ify setup).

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

If `config.json` can't be read (a typo, say), spark logs a warning and uses default settings, and leaves the file
alone so you can fix it. An unreadable activity log is started over. Both files are saved in a way that a crash
can't leave them half-written.

## Development

Built with the [GTNH buildscript](https://github.com/GTNewHorizons/GTNHGradle):

```
./gradlew build          # mod jar in build/libs, runs the tests
./gradlew runClient      # or runServer: Java 8
./gradlew runClient25    # or runServer25: Java 25 with lwjgl3ify and Hodgepodge, like GTNH on modern Java
```

On Windows, both run the Java engine: async-profiler only works on Linux and macOS.

Things worth knowing before changing code:

- **Upload format**: `ViewerFormatCompatibilityTest` checks our `.proto` files and real payloads against a pinned copy
  of the viewer's schema in `src/viewerProto/` (see the comment in `build.gradle.kts`). New fields on viewer messages
  must use numbers from 1000 up. When the viewer changes, refresh that copy from
  [lucko/spark-viewer](https://github.com/lucko/spark-viewer) and follow what the test reports.
- **Data version**: reports carry `PlatformMetadata.sparknh_data_version` (field 1000) next to upstream's
  `spark_data_version`, which stays upstream's value. Readers check it to know what sparkNH-only data to expect:
  0 or missing means upstream data only. When a release adds or changes fields, raise `SPARKNH_DATA_VERSION` in
  `SparkMetadata` and note what the new value adds in the comment on the field in `spark.proto`.
- **Upstream sync**: `src/main/java/me/lucko/spark/{api,common}` is upstream's `spark-api`/`spark-common` with GTNH
  changes. Upstream commits can be applied with
  `git format-patch -1 <sha> --stdout -- spark-common spark-api | git apply -p2 --3way` (with `upstream` pointing at lucko/spark).
  Code that only other platforms used is gone (server config export, data packs, extra platform metadata), so
  upstream changes to it can be skipped.
- **Shading**: every bundled library is relocated under `me.lucko.spark.lib` (`addon.gradle`), so the jar only holds
  `me/lucko/spark` classes. The bundled async-profiler natives (`src/main/resources/spark-native`) are upstream's
  builds and rely on the same relocation as upstream.
- **Protobuf**: we use the full `protobuf-java` runtime with standard generated classes, where upstream uses
  `protobuf-javalite`. The lite runtime needs `sun.misc.Unsafe`: Java 24+ prints a warning for it, and a later Java
  will block it by default, which would stop spark from building reports. The upload format is the same either way.
  Keep `protoc` (`build.gradle.kts`) and `protobuf-java` (`dependencies.gradle`) on the same version.
- **Old Gson at runtime**: we compile against Gson 2.7, but 1.7.10 on Java 8 has Gson 2.2.4. Stick to Gson APIs that
  exist there (for example `JsonArray.add(JsonElement)`, not `add(String)`).
- **Mixin attribution** (`Forge1710ClassSourceLookup`) reads Mixin reflectively; spark doesn't depend on it. Tests use
  small stand-ins under `src/test/java/org/spongepowered`.

## License

spark is released under the GNU GPLv3, see [`LICENSE.txt`](LICENSE.txt).
The API (`me.lucko.spark.api`) is released under the MIT license, see [`LICENSE-API.txt`](LICENSE-API.txt).

spark is made by [lucko](https://github.com/lucko) and contributors, and is itself a fork of
[WarmRoast](https://github.com/sk89q/WarmRoast) by sk89q (also GPLv3).
