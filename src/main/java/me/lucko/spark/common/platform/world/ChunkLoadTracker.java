/*
 * This file is part of spark.
 *
 *  Copyright (c) lucko (Luck) <luck@lucko.me>
 *  Copyright (c) contributors
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 3 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */

package me.lucko.spark.common.platform.world;

import me.lucko.spark.common.sampler.window.ProfilingWindowUtils;
import me.lucko.spark.proto.SparkSamplerProtos.ChunkLoadStatistics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * GTNH: counts chunk loads per chunk while a profile runs, to find chunks loaded over and over, with what loaded them
 * and what queued their unloads. The platform reports from the server thread; each sampler counts in its own
 * {@link Session}.
 */
public final class ChunkLoadTracker {
    /** A chunk loaded this often is churning: players alone rarely load one more than a few times in an hour. */
    static final int MIN_LOADS = 4;
    static final int MAX_LISTED = 32;
    static final int MAX_LISTED_CAUSES = 5;
    /** Distinct causes kept per chunk; the rest count as OTHER. */
    static final int MAX_CAUSES = 16;
    /** Chunks counted at once; past it, chunks loaded only once are dropped (world generation, exploring). */
    static final int MAX_TRACKED = 50_000;
    /** Stack walks for load causes, and as many for unload causes, at most this many a second (about 30 µs each)... */
    static final int CAUSES_PER_SECOND = 100;
    /** ...spread out: at most a tenth of them in any 100 ms, so one tick can't take them all. */
    static final long CAUSE_BUCKET_NANOS = 100_000_000L;
    static final String OTHER = "(other)";
    static final String UNKNOWN = "(unknown)";
    /** Loads Forge queued and finished at the start of a tick: only players' chunk loading queues them. */
    static final String QUEUED = "(players, queued load)";

    /** Frames of the chunk loading itself, skipped to find what asked for the chunk. */
    private static final String[] LOADING_CODE = {
            "java.", "javax.", "sun.", "jdk.", "com.sun.",
            "me.lucko.spark.",
            "cpw.mods.fml.common.eventhandler.",
            "net.minecraftforge.common.chunkio.", "net.minecraftforge.common.util.AsynchronousExecutor",
            "net.minecraftforge.event.",
            "net.minecraft.world.World", "net.minecraft.world.chunk.", "net.minecraft.world.gen.ChunkProviderServer",
    };
    /** Frames of queueing an unload, skipped to find what asked for it. */
    private static final String[] QUEUEING_CODE = {
            "java.", "javax.", "sun.", "jdk.",
            "me.lucko.spark.",
            "it.unimi.dsi.fastutil.",
            "org.bukkit.craftbukkit.util.LongHashSet",
            "net.minecraft.world.gen.ChunkProviderServer",
    };

    private final LongSupplier nanoTime;
    private volatile Session current;
    private final Map<Integer, Integer> tickLoads = new HashMap<>(); // this tick's loads by dimension, for slow ticks

    public ChunkLoadTracker() {
        this(System::nanoTime);
    }

    ChunkLoadTracker(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    Session startSession() {
        return startSession(0, 0);
    }

    /**
     * Starts counting for a new profile; loads go to it until another session starts or it is closed.
     *
     * @param window the profile's first window
     * @param startTime the profile's start, in ms
     */
    public Session startSession(int window, long startTime) {
        Session session = new Session(window, startTime);
        this.current = session;
        return session;
    }

    /**
     * A chunk was loaded into a server world.
     *
     * @param cause what asked for it, see {@link #cause}; only called for some loads
     */
    public void onLoad(int dimension, String worldName, int x, int z, Supplier<String> cause) {
        Session session = this.current;
        if (session != null) {
            session.load(dimension, worldName, x, z, cause);
            synchronized (this.tickLoads) {
                this.tickLoads.merge(dimension, 1, Integer::sum);
            }
        }
    }

    /** A tick starts: the chunk loads counted for the last one are dropped. */
    public void startTick() {
        synchronized (this.tickLoads) {
            if (!this.tickLoads.isEmpty()) {
                this.tickLoads.clear();
            }
        }
    }

    /** Chunks loaded since the tick started, by dimension, while a profile runs. */
    public Map<Integer, Integer> tickLoads() {

        synchronized (this.tickLoads) {
            return new HashMap<>(this.tickLoads);
        }
    }

    public void onUnload(int dimension, String worldName, int x, int z) {
        Session session = this.current;
        if (session != null) {
            session.unload(dimension, worldName, x, z);
        }
    }

    /**
     * A chunk was queued to unload (it unloads at a later tick, unless something asks for it first).
     *
     * @param cause what queued it, see {@link #unloadCause}; only called for some
     */
    public void onUnloadQueued(int dimension, int x, int z, Supplier<String> cause) {
        Session session = this.current;
        if (session != null) {
            session.unloadQueued(dimension, x, z, cause);
        }
    }

    /** "class.method" of the first frame outside the chunk loading code. */
    public static String cause(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (cls.startsWith("net.minecraft.server.MinecraftServer")) {
                return QUEUED; // straight from the tick loop: ChunkIOExecutor.tick finishing queued loads
            }
            if (!startsWithAny(cls, LOADING_CODE)) {
                return cls + "." + frame.getMethodName();
            }
        }
        return UNKNOWN;
    }

    /** "class.method" of the first frame outside the unload queue code. */
    public static String unloadCause(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            if (!startsWithAny(frame.getClassName(), QUEUEING_CODE)) {
                return frame.getClassName() + "." + frame.getMethodName();
            }
        }
        return UNKNOWN;
    }

    private static boolean startsWithAny(String cls, String[] prefixes) {
        for (String prefix : prefixes) {
            if (cls.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * One profile's counts. They follow the profile's kept history (an hour of windows): every hour the counts start
     * over, so an export has the last one to two hours.
     */
    public final class Session {
        private final long startTime;
        private Counts current;
        private Counts previous;
        private final Tokens loadTokens = new Tokens();
        private final Tokens unloadTokens = new Tokens();

        Session(int window, long startTime) {
            this.startTime = startTime;
            this.current = new Counts(window, startTime);
        }

        /** Stops counting: a later export still has what was counted. */
        public void close() {
            if (ChunkLoadTracker.this.current == this) {
                ChunkLoadTracker.this.current = null;
            }
        }

        /**
         * Called as the profile moves to a new window and drops the windows older than its history.
         *
         * @param window the new window
         * @param now the time, in ms
         */
        public synchronized void rotate(int window, long now) {
            if (window - this.current.window >= ProfilingWindowUtils.HISTORY_SIZE) {
                this.previous = this.current;
                this.current = new Counts(window, now);
            }
        }

        synchronized void load(int dimension, String worldName, int x, int z, Supplier<String> cause) {
            Counts counts = this.current;
            World world = counts.world(dimension, worldName);
            world.loads++;
            long key = key(x, z);
            Entry entry = world.chunks.get(key);
            if (entry == null) {
                entry = newEntry(world, key);
                if (entry == null) {
                    counts.untrackedLoads++;
                    return;
                }
            }
            entry.loads++;
            if (entry.loads + loadsBefore(dimension, key) >= 2 && this.loadTokens.take()) {
                entry.causes.add(cause.get(), 1);
            }
        }

        /** Null when the counts are full. */
        private Entry newEntry(World world, long key) {
            Counts counts = this.current;
            if (counts.tracked >= MAX_TRACKED && !counts.makeRoom(this.previous)) {
                return null;
            }
            Entry entry = new Entry();
            world.chunks.put(key, entry);
            counts.tracked++;
            return entry;
        }

        private int loadsBefore(int dimension, long key) {
            return this.previous == null ? 0 : loads(this.previous.worlds.get(dimension), key);
        }

        synchronized void unload(int dimension, String worldName, int x, int z) {
            World world = this.current.world(dimension, worldName);
            world.unloads++;
            long key = key(x, z);
            Entry entry = world.chunks.get(key);
            if (entry == null && loadsBefore(dimension, key) > 0) { // counts started over since its last load
                entry = newEntry(world, key);
            }
            if (entry != null) {
                entry.unloads++;
            }
        }

        /** Only for chunks loaded twice or more: the ones that may churn. */
        synchronized void unloadQueued(int dimension, int x, int z, Supplier<String> cause) {
            long key = key(x, z);
            World world = this.current.worlds.get(dimension);
            Entry entry = world == null ? null : world.chunks.get(key);
            int loads = (entry == null ? 0 : entry.loads) + loadsBefore(dimension, key);
            if (loads < 2 || !this.unloadTokens.take()) {
                return;
            }
            if (entry == null) { // loaded before the counts started over
                entry = newEntry(this.current.world(dimension, this.previous.worlds.get(dimension).name), key);
                if (entry == null) {
                    return;
                }
            }
            entry.unloadCauses.add(cause.get(), 1);
        }

        /** Limits stack walks: a tenth of a second's worth per 100 ms. */
        private final class Tokens {
            private long bucket = Long.MIN_VALUE;
            private int taken;

            boolean take() {
                long now = ChunkLoadTracker.this.nanoTime.getAsLong() / CAUSE_BUCKET_NANOS;
                if (now != this.bucket) {
                    this.bucket = now;
                    this.taken = 0;
                }
                return this.taken++ < CAUSES_PER_SECOND / 10;
            }
        }

        public ChunkLoadStatistics toProto() {
            Counts previous;
            Counts current;
            synchronized (this) { // the server thread waits on this lock: copy only what may be listed
                previous = this.previous;
                current = this.current.copyForExport(previous);
            }
            Counts all = previous == null ? current : Counts.merge(previous, current); // previous no longer changes
            ChunkLoadStatistics.Builder out = ChunkLoadStatistics.newBuilder()
                    .setUntrackedLoads(all.untrackedLoads)
                    .setMinLoads(MIN_LOADS)
                    .setSince(Math.max(0, all.startTime - this.startTime));
            List<Listed> churning = new ArrayList<>();
            int loads = 0;
            int unloads = 0;
            int worldIndex = 0;
            for (Map.Entry<Integer, World> e : all.worlds.entrySet()) {
                World world = e.getValue();
                out.addWorlds(ChunkLoadStatistics.World.newBuilder()
                        .setName(world.name)
                        .setDimension(e.getKey())
                        .setLoads(world.loads)
                        .setUnloads(world.unloads));
                loads += world.loads;
                unloads += world.unloads;
                for (Map.Entry<Long, Entry> chunk : world.chunks.entrySet()) {
                    if (chunk.getValue().loads >= MIN_LOADS) {
                        churning.add(new Listed(worldIndex, chunk.getKey(), chunk.getValue()));
                    }
                }
                worldIndex++;
            }
            out.setLoads(loads).setUnloads(unloads).setChurningChunks(churning.size());

            churning.sort(Comparator.comparingInt((Listed l) -> l.entry.loads).reversed());
            Map<String, Integer> causeIndex = new HashMap<>();
            for (Listed listed : churning.subList(0, Math.min(MAX_LISTED, churning.size()))) {
                ChunkLoadStatistics.Chunk.Builder chunk = ChunkLoadStatistics.Chunk.newBuilder()
                        .setWorld(listed.world)
                        .setX((int) listed.key)
                        .setZ((int) (listed.key >> 32))
                        .setLoads(listed.entry.loads)
                        .setUnloads(listed.entry.unloads);
                for (Map.Entry<String, Integer> cause : listed.entry.causes.top()) {
                    chunk.addCauses(causeIndex(out, causeIndex, cause.getKey())).addCauseCounts(cause.getValue());
                }
                for (Map.Entry<String, Integer> cause : listed.entry.unloadCauses.top()) {
                    chunk.addUnloadCauses(causeIndex(out, causeIndex, cause.getKey())).addUnloadCauseCounts(cause.getValue());
                }
                out.addChunks(chunk);
            }
            return out.build();
        }
    }

    private static int causeIndex(ChunkLoadStatistics.Builder out, Map<String, Integer> causeIndex, String cause) {
        Integer index = causeIndex.get(cause);
        if (index == null) {
            index = causeIndex.size();
            causeIndex.put(cause, index);
            out.addCauses(cause);
        }
        return index;
    }

    private static int loads(World world, long key) {
        Entry entry = world == null ? null : world.chunks.get(key);
        return entry == null ? 0 : entry.loads;
    }

    private static long key(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
    }

    /** The counts of one stretch of a session, up to an hour. */
    private static final class Counts {
        final int window;
        final long startTime;
        final Map<Integer, World> worlds = new LinkedHashMap<>();
        int tracked;
        boolean saturated;
        int untrackedLoads;

        Counts(int window, long startTime) {
            this.window = window;
            this.startTime = startTime;
        }

        World world(int dimension, String name) {
            return this.worlds.computeIfAbsent(dimension, d -> new World(name));
        }

        /**
         * Drops chunks loaded once, counting {@code previous}'s loads too; gives up until the counts start over if
         * that frees too little.
         */
        boolean makeRoom(Counts previous) {
            if (this.saturated) {
                return false;
            }
            for (Map.Entry<Integer, World> w : this.worlds.entrySet()) {
                World before = previous == null ? null : previous.worlds.get(w.getKey());
                Iterator<Map.Entry<Long, Entry>> it = w.getValue().chunks.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<Long, Entry> chunk = it.next();
                    Entry entry = chunk.getValue();
                    if (entry.loads + loads(before, chunk.getKey()) <= 1) {
                        it.remove();
                        this.tracked--;
                        this.untrackedLoads += entry.loads;
                    }
                }
            }
            this.saturated = this.tracked >= MAX_TRACKED * 3 / 4;
            return !this.saturated;
        }

        /** World totals, and only the chunks that may list once merged with {@code previous}. */
        Counts copyForExport(Counts previous) {
            Counts out = new Counts(this.window, this.startTime);
            out.untrackedLoads = this.untrackedLoads;
            for (Map.Entry<Integer, World> e : this.worlds.entrySet()) {
                World world = e.getValue();
                World copy = out.world(e.getKey(), world.name);
                copy.loads = world.loads;
                copy.unloads = world.unloads;
                World before = previous == null ? null : previous.worlds.get(e.getKey());
                world.chunks.forEach((key, entry) -> {
                    if (entry.loads + loads(before, key) >= MIN_LOADS) {
                        Entry kept = new Entry();
                        kept.add(entry);
                        copy.chunks.put(key, kept);
                    }
                });
            }
            return out;
        }

        static Counts merge(Counts older, Counts newer) {
            Counts out = new Counts(older.window, older.startTime);
            out.untrackedLoads = older.untrackedLoads + newer.untrackedLoads;
            for (Counts counts : new Counts[]{older, newer}) {
                for (Map.Entry<Integer, World> e : counts.worlds.entrySet()) {
                    World world = out.world(e.getKey(), e.getValue().name);
                    world.loads += e.getValue().loads;
                    world.unloads += e.getValue().unloads;
                    e.getValue().chunks.forEach((key, entry) -> world.chunks.computeIfAbsent(key, k -> new Entry()).add(entry));
                }
            }
            return out;
        }
    }

    private static final class World {
        final String name;
        final Map<Long, Entry> chunks = new HashMap<>();
        int loads;
        int unloads;

        World(String name) {
            this.name = name;
        }
    }

    private static final class Entry {
        int loads;
        int unloads;
        final Causes causes = new Causes();
        final Causes unloadCauses = new Causes();

        void add(Entry other) {
            this.loads += other.loads;
            this.unloads += other.unloads;
            other.causes.counts.forEach(this.causes::add);
            other.unloadCauses.counts.forEach(this.unloadCauses::add);
        }
    }

    private static final class Causes {
        final Map<String, Integer> counts = new HashMap<>(4);

        void add(String cause, int count) {
            if (this.counts.size() >= MAX_CAUSES && !this.counts.containsKey(cause)) {
                cause = OTHER;
            }
            this.counts.merge(cause, count, Integer::sum);
        }

        /** The most counted, most first. */
        List<Map.Entry<String, Integer>> top() {
            List<Map.Entry<String, Integer>> causes = new ArrayList<>(this.counts.entrySet());
            causes.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
            return causes.subList(0, Math.min(MAX_LISTED_CAUSES, causes.size()));
        }
    }

    private static final class Listed {
        final int world;
        final long key;
        final Entry entry;

        Listed(int world, long key, Entry entry) {
            this.world = world;
            this.key = key;
            this.entry = entry;
        }
    }
}
