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
 * GTNH: counts chunk loads per chunk while a profile runs, to find chunks loaded over and over. The platform reports
 * loads and unloads from the server thread; each sampler counts in its own {@link Session}.
 */
public final class ChunkLoadTracker {
    /** A chunk loaded this often in one profile is churning: players alone rarely load one more than a few times. */
    static final int MIN_LOADS = 4;
    static final int MAX_LISTED = 32;
    static final int MAX_LISTED_CAUSES = 5;
    /** Distinct causes kept per chunk; the rest count as OTHER. */
    static final int MAX_CAUSES = 16;
    /** Chunks counted at once; past it, chunks loaded only once are dropped (world generation, exploring). */
    static final int MAX_TRACKED = 50_000;
    /** Stack walks for causes, at most this many a second: about 30 µs each on a deep server stack. */
    static final int CAUSES_PER_SECOND = 100;
    static final String OTHER = "(other)";
    static final String UNKNOWN = "(unknown)";

    /** Frames of the chunk loading itself, skipped to find what asked for the chunk. */
    private static final String[] LOADING_CODE = {
            "java.", "javax.", "sun.", "jdk.", "com.sun.",
            "me.lucko.spark.",
            "cpw.mods.fml.common.eventhandler.",
            "net.minecraftforge.common.chunkio.", "net.minecraftforge.event.",
            "net.minecraft.world.World", "net.minecraft.world.chunk.", "net.minecraft.world.gen.ChunkProviderServer",
    };

    private final LongSupplier nanoTime;
    private volatile Session current;

    public ChunkLoadTracker() {
        this(System::nanoTime);
    }

    ChunkLoadTracker(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
    }

    /** Starts counting for a new profile; loads go to it until another session starts or it is closed. */
    public Session startSession() {
        Session session = new Session();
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
        }
    }

    public void onUnload(int dimension, String worldName, int x, int z) {
        Session session = this.current;
        if (session != null) {
            session.unload(dimension, worldName, x, z);
        }
    }

    /** "class.method" of the first frame outside the chunk loading code. */
    public static String cause(StackTraceElement[] stack) {
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (!isLoadingCode(cls)) {
                return cls + "." + frame.getMethodName();
            }
        }
        return UNKNOWN;
    }

    private static boolean isLoadingCode(String cls) {
        for (String prefix : LOADING_CODE) {
            if (cls.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    public final class Session {
        private final Map<Integer, World> worlds = new LinkedHashMap<>();
        private int tracked;
        private boolean saturated;
        private int untrackedLoads;
        private long secondStart = Long.MIN_VALUE;
        private int causesThisSecond;

        /** Stops counting: a later export still has what was counted. */
        public void close() {
            if (ChunkLoadTracker.this.current == this) {
                ChunkLoadTracker.this.current = null;
            }
        }

        synchronized void load(int dimension, String worldName, int x, int z, Supplier<String> cause) {
            World world = world(dimension, worldName);
            world.loads++;
            long key = key(x, z);
            Entry entry = world.chunks.get(key);
            if (entry == null) {
                if (this.tracked >= MAX_TRACKED && !makeRoom()) {
                    this.untrackedLoads++;
                    return;
                }
                entry = new Entry();
                world.chunks.put(key, entry);
                this.tracked++;
            }
            entry.loads++;
            if (entry.loads >= 2 && takeCauseToken()) {
                entry.addCause(cause.get());
            }
        }

        synchronized void unload(int dimension, String worldName, int x, int z) {
            World world = world(dimension, worldName);
            world.unloads++;
            Entry entry = world.chunks.get(key(x, z));
            if (entry != null) {
                entry.unloads++;
            }
        }

        private World world(int dimension, String name) {
            return this.worlds.computeIfAbsent(dimension, d -> new World(name));
        }

        /** Drops chunks loaded once; gives up for good when that frees too little (huge churn, unlikely). */
        private boolean makeRoom() {
            if (this.saturated) {
                return false;
            }
            for (World world : this.worlds.values()) {
                Iterator<Entry> it = world.chunks.values().iterator();
                while (it.hasNext()) {
                    if (it.next().loads <= 1) {
                        it.remove();
                        this.tracked--;
                    }
                }
            }
            this.saturated = this.tracked >= MAX_TRACKED * 3 / 4;
            return !this.saturated;
        }

        private boolean takeCauseToken() {
            long second = ChunkLoadTracker.this.nanoTime.getAsLong() / 1_000_000_000L;
            if (second != this.secondStart) {
                this.secondStart = second;
                this.causesThisSecond = 0;
            }
            return this.causesThisSecond++ < CAUSES_PER_SECOND;
        }

        public synchronized ChunkLoadStatistics toProto() {
            ChunkLoadStatistics.Builder out = ChunkLoadStatistics.newBuilder()
                    .setUntrackedLoads(this.untrackedLoads)
                    .setMinLoads(MIN_LOADS);
            List<Listed> churning = new ArrayList<>();
            int loads = 0;
            int unloads = 0;
            int worldIndex = 0;
            for (Map.Entry<Integer, World> e : this.worlds.entrySet()) {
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
                List<Map.Entry<String, Integer>> causes = new ArrayList<>(listed.entry.causes.entrySet());
                causes.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
                for (Map.Entry<String, Integer> cause : causes.subList(0, Math.min(MAX_LISTED_CAUSES, causes.size()))) {
                    Integer index = causeIndex.get(cause.getKey());
                    if (index == null) {
                        index = causeIndex.size();
                        causeIndex.put(cause.getKey(), index);
                        out.addCauses(cause.getKey());
                    }
                    chunk.addCauses(index).addCauseCounts(cause.getValue());
                }
                out.addChunks(chunk);
            }
            return out.build();
        }
    }

    private static long key(int x, int z) {
        return ((long) z << 32) | (x & 0xFFFFFFFFL);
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
        final Map<String, Integer> causes = new HashMap<>(4);

        void addCause(String cause) {
            if (this.causes.size() >= MAX_CAUSES && !this.causes.containsKey(cause)) {
                cause = OTHER;
            }
            this.causes.merge(cause, 1, Integer::sum);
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
