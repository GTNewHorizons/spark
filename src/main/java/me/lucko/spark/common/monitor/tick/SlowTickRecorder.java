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

package me.lucko.spark.common.monitor.tick;

import me.lucko.spark.common.sampler.window.ProfilingWindowUtils;
import me.lucko.spark.common.tick.TickReporter;
import me.lucko.spark.common.util.TimeUtil;
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickStatistics;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * GTNH: keeps a profile's slowest ticks, with the time garbage collection stopped the game in each. Counted per
 * profiling window, so they are dropped along with the profile's older windows.
 */
public class SlowTickRecorder implements TickReporter.Callback, AutoCloseable {
    public static final double THRESHOLD = 50; // ms: longer than a tick at 20 TPS
    public static final int MAX_LISTED = 500;
    static final double[] BUCKET_BOUNDS = {THRESHOLD, 100, 200, 500, 1000, 5000};
    private static final Comparator<Tick> BY_DURATION = Comparator.comparingDouble((Tick t) -> t.duration);

    private static final List<GarbageCollectorMXBean> PAUSING_COLLECTORS = ManagementFactory.getGarbageCollectorMXBeans().stream()
            .filter(bean -> pauses(bean.getName()))
            .collect(Collectors.toList());

    private final TickReporter reporter;
    private final long startTime;
    private final LongSupplier clock;
    private final LongSupplier gcTime;
    private final boolean perWindow;
    private final TickDetails.Provider details; // null: none on this platform
    private volatile SlowTickTrees trees; // null: no call trees (no sampler sends samples)

    private final TreeMap<Integer, Window> windows = new TreeMap<>();
    private Window lastWindow;
    private boolean pruned;
    private long gcAtTickStart = -1;

    SlowTickRecorder(TickReporter reporter, long startTime, LongSupplier clock, LongSupplier gcTime, boolean perWindow) {
        this(reporter, startTime, clock, gcTime, perWindow, null);
    }

    SlowTickRecorder(TickReporter reporter, long startTime, LongSupplier clock, LongSupplier gcTime, boolean perWindow,
                     TickDetails.Provider details) {
        this.reporter = reporter;
        this.perWindow = perWindow;
        this.details = details;
        this.startTime = startTime;
        this.clock = clock;
        this.gcTime = gcTime;
    }

    /**
     * @param perWindow false for a profile that keeps every window: its ticks are kept as one
     * @param details what slow ticks did, or null if the platform can't tell
     */
    public static SlowTickRecorder start(TickReporter reporter, long startTime, boolean perWindow, TickDetails.Provider details) {
        SlowTickRecorder recorder = new SlowTickRecorder(reporter, startTime, TimeUtil::monotonicCurrentTimeMillis, SlowTickRecorder::pauseTime, perWindow, details);
        reporter.addCallback(recorder);
        return recorder;
    }

    // collectors whose time is concurrent work, not pauses: G1 Concurrent GC, ZGC/Shenandoah Cycles, CMS
    static boolean pauses(String collector) {
        return !(collector.contains("Concurrent") || collector.contains("Cycles") || collector.equals("ZGC"));
    }

    private static long pauseTime() {
        long total = 0;
        for (GarbageCollectorMXBean bean : PAUSING_COLLECTORS) {
            total += Math.max(0, bean.getCollectionTime());
        }
        return total;
    }

    @Override
    public void onTickStart() {
        this.gcAtTickStart = this.gcTime.getAsLong();
        if (this.details != null) {
            this.details.onTickStart();
        }
        SlowTickTrees trees = this.trees;
        if (trees != null) {
            trees.tickStarted();
        }
    }

    /**
     * Keeps call trees of the slowest ticks, from the samples given to {@link #sample}.
     */
    public void recordTrees(SlowTickTrees trees) {
        this.trees = trees;
    }

    /**
     * A profiler sample, for the slow ticks' call trees.
     *
     * @param nanos when it was taken, {@link System#nanoTime()}
     */
    public <T> void sample(long nanos, String thread, T[] stack, SlowTickTrees.Frames<T> frames) {
        sample(nanos, thread, stack, frames, 1);
    }

    /** @param weight how many samples it stands for */
    public <T> void sample(long nanos, String thread, T[] stack, SlowTickTrees.Frames<T> frames, int weight) {
        SlowTickTrees trees = this.trees;
        if (trees != null) {
            trees.add(nanos, thread, stack, frames, weight);
        }
    }

    /** @see SlowTickTrees#samplesUntil */
    public void samplesUntil(long nanos) {
        SlowTickTrees trees = this.trees;
        if (trees != null) {
            trees.samplesUntil(nanos);
        }
    }


    @Override
    public void onTick(double duration) {
        ended(duration, 0, 0, false);
    }

    @Override
    public void onTick(double duration, long startNanos, long endNanos) {
        ended(duration, startNanos, endNanos, true);
    }

    /** @param timed false if the reporter didn't say when the tick ran: then it ended now */
    private synchronized void ended(double duration, long startNanos, long endNanos, boolean timed) {
        long gcAtStart = this.gcAtTickStart; // -1: the tick started before this profile
        this.gcAtTickStart = -1;
        long end = this.clock.getAsLong();
        int id = this.perWindow ? ProfilingWindowUtils.monotonicTimeToWindow(end) : 0;
        Window window = this.lastWindow;
        if (window == null || window.id != id) {
            window = this.windows.computeIfAbsent(id, Window::new);
            this.lastWindow = window;
        }
        window.ticks++;
        // a profile can start during a slow tick: count that tick from the start
        long start = Math.max(0, end - this.startTime - (long) duration);
        SlowTickTrees trees = this.trees;
        if (trees != null) {
            if (timed) {
                trees.tickEnded(startNanos, endNanos, duration, start, id);
            } else {
                trees.tickEnded(duration, start, id);
            }
        }
        if (duration < THRESHOLD) {
            return;
        }
        boolean seenStart = gcAtStart >= 0;
        int gc = seenStart ? (int) (this.gcTime.getAsLong() - gcAtStart) : 0;
        window.add(new Tick(start, (float) duration, gc, seenStart ? captureDetails() : null));
    }

    private TickDetails captureDetails() {
        if (this.details == null) {
            return null;
        }
        try {
            return this.details.capture();
        } catch (RuntimeException | LinkageError e) {
            return null; // never break the tick: the tick is listed without them
        }
    }

    /**
     * Drops the windows the profile drops.
     *
     * @param predicate true for the windows to drop
     */
    public synchronized void prune(IntPredicate predicate) {
        SlowTickTrees trees = this.trees;
        if (trees != null) {
            trees.prune(predicate);
        }
        if (this.windows.keySet().removeIf(predicate::test)) {
            this.pruned = true;
            this.lastWindow = null;
        }
    }

    synchronized int windowCount() {
        return this.windows.size();
    }

    @Override
    public void close() {
        this.reporter.removeCallback(this);
        if (this.details != null) {
            this.details.close();
        }
    }


    public SlowTickStatistics toProto() {
        SlowTickTrees.Snapshot trees;
        SlowTickStatistics.Builder proto;
        synchronized (this) {
            proto = statistics();
            Set<Long> listed = new HashSet<>(proto.getStartsList()); // a slow tick's start, in ms, is its own
            trees = this.trees == null ? null : this.trees.snapshot(listed::contains);
        }
        if (trees != null) {
            trees.export(proto); // outside the lock: building the trees can take a while
        }
        return proto.build();
    }

    private SlowTickStatistics.Builder statistics() {

        int ticks = 0;
        int slowTicks = 0;
        double slowTime = 0;
        double slowGcTime = 0;
        int[] bucketCounts = new int[BUCKET_BOUNDS.length];
        PriorityQueue<Tick> slowest = new PriorityQueue<>(BY_DURATION);
        for (Window window : this.windows.values()) {
            ticks += window.ticks;
            slowTicks += window.slowTicks;
            slowTime += window.slowTime;
            slowGcTime += window.slowGcTime;
            for (int i = 0; i < bucketCounts.length; i++) {
                bucketCounts[i] += window.bucketCounts[i];
            }
            for (Tick tick : window.slowest) {
                keepSlowest(slowest, tick);
            }
        }

        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder()
                .setThreshold(THRESHOLD)
                .setTicks(ticks)
                .setSlowTicks(slowTicks)
                .setSlowTime(slowTime)
                .setSlowGcTime(slowGcTime);
        if (this.pruned && !this.windows.isEmpty()) {
            long windowStart = (long) this.windows.firstKey() * ProfilingWindowUtils.WINDOW_SIZE_MILLIS - ProfilingWindowUtils.WINDOW_ADJUSTMENT_MILLIS;
            proto.setSince(Math.max(0, windowStart - this.startTime));
        }
        for (int i = 0; i < BUCKET_BOUNDS.length; i++) {
            proto.addBucketBounds(BUCKET_BOUNDS[i]).addBucketCounts(bucketCounts[i]);
        }
        List<Tick> listed = new ArrayList<>(slowest);
        listed.sort(Comparator.comparingLong(t -> t.start));
        for (Tick tick : listed) {
            proto.addStarts(tick.start).addDurations(tick.duration).addGcTimes(tick.gc);
        }
        if (listed.stream().anyMatch(t -> t.details != null)) {
            addDetails(proto, listed);
        }
        return proto;
    }

    // a tick without details (one that failed to measure, or started before the profile) is sent as empty
    private static void addDetails(SlowTickStatistics.Builder proto, List<Tick> listed) {
        Map<String, Integer> worlds = new HashMap<>();
        for (Tick tick : listed) {
            TickDetails d = tick.details;
            if (d == null) {
                proto.addWorldCounts(0).addOtherWorldTimes(0).addChunkLoads(0).addChunkLoadWorlds(-1).addSaves(false);
                continue;
            }
            proto.addWorldCounts(d.worlds.length);
            for (int i = 0; i < d.worlds.length; i++) {
                proto.addWorldIndexes(index(proto, worlds, d.worlds[i])).addWorldTimes(d.worldTimes[i]);
            }
            proto.addOtherWorldTimes(d.otherWorldTime)
                    .addChunkLoads(d.chunkLoads)
                    .addChunkLoadWorlds(d.chunkLoadWorld == null ? -1 : index(proto, worlds, d.chunkLoadWorld))
                    .addSaves(d.save);
        }
    }

    private static int index(SlowTickStatistics.Builder proto, Map<String, Integer> worlds, String world) {
        return worlds.computeIfAbsent(world == null ? "?" : world, w -> {
            proto.addWorlds(w);
            return proto.getWorldsCount() - 1;
        });
    }

    private static void keepSlowest(PriorityQueue<Tick> slowest, Tick tick) {
        if (slowest.size() < MAX_LISTED) {
            slowest.add(tick);
        } else if (tick.duration > slowest.peek().duration) {
            slowest.poll();
            slowest.add(tick);
        }
    }

    private static final class Window {
        final int id;
        final PriorityQueue<Tick> slowest = new PriorityQueue<>(BY_DURATION);
        final int[] bucketCounts = new int[BUCKET_BOUNDS.length];
        int ticks;
        int slowTicks;
        double slowTime;
        double slowGcTime;

        Window(int id) {
            this.id = id;
        }

        void add(Tick tick) {
            this.slowTicks++;
            this.slowTime += tick.duration;
            this.slowGcTime += tick.gc;
            int bucket = 0;
            while (bucket + 1 < BUCKET_BOUNDS.length && tick.duration >= BUCKET_BOUNDS[bucket + 1]) {
                bucket++;
            }
            this.bucketCounts[bucket]++;
            keepSlowest(this.slowest, tick);
        }
    }

    private static final class Tick {
        final long start;
        final float duration;
        final int gc;
        final TickDetails details; // null: none on this platform, measuring failed, or it started before the profile


        Tick(long start, float duration, int gc, TickDetails details) {
            this.start = start;
            this.duration = duration;
            this.gc = gc;
            this.details = details;
        }
    }
}
