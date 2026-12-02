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

import me.lucko.spark.common.tick.TickReporter;
import me.lucko.spark.common.util.TimeUtil;
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickStatistics;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * GTNH: keeps a profile's slowest ticks, with the time garbage collection stopped the game in each.
 */
public class SlowTickRecorder implements TickReporter.Callback, AutoCloseable {
    public static final double THRESHOLD = 50; // ms: longer than a tick at 20 TPS
    public static final int MAX_LISTED = 500;
    static final double[] BUCKET_BOUNDS = {THRESHOLD, 100, 200, 500, 1000, 5000};

    private static final List<GarbageCollectorMXBean> PAUSING_COLLECTORS = ManagementFactory.getGarbageCollectorMXBeans().stream()
            .filter(bean -> pauses(bean.getName()))
            .collect(Collectors.toList());

    private final TickReporter reporter;
    private final long startTime;
    private final LongSupplier clock;
    private final LongSupplier gcTime;

    private final PriorityQueue<Tick> slowest = new PriorityQueue<>(Comparator.comparingDouble((Tick t) -> t.duration));
    private final int[] bucketCounts = new int[BUCKET_BOUNDS.length];
    private int ticks;
    private int slowTicks;
    private double slowTime;
    private double slowGcTime;
    private long gcAtTickStart = -1;

    SlowTickRecorder(TickReporter reporter, long startTime, LongSupplier clock, LongSupplier gcTime) {
        this.reporter = reporter;
        this.startTime = startTime;
        this.clock = clock;
        this.gcTime = gcTime;
    }

    public static SlowTickRecorder start(TickReporter reporter, long startTime) {
        SlowTickRecorder recorder = new SlowTickRecorder(reporter, startTime, TimeUtil::monotonicCurrentTimeMillis, SlowTickRecorder::pauseTime);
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
    }

    @Override
    public synchronized void onTick(double duration) {
        long gcAtStart = this.gcAtTickStart;
        this.gcAtTickStart = -1;
        this.ticks++;
        if (duration < THRESHOLD) {
            return;
        }

        int gc = gcAtStart < 0 ? 0 : (int) (this.gcTime.getAsLong() - gcAtStart);
        int start = (int) (this.clock.getAsLong() - this.startTime - (long) duration);
        this.slowTicks++;
        this.slowTime += duration;
        this.slowGcTime += gc;
        int bucket = 0;
        while (bucket + 1 < BUCKET_BOUNDS.length && duration >= BUCKET_BOUNDS[bucket + 1]) {
            bucket++;
        }
        this.bucketCounts[bucket]++;

        if (this.slowest.size() < MAX_LISTED) {
            this.slowest.add(new Tick(start, (float) duration, gc));
        } else if (duration > this.slowest.peek().duration) {
            this.slowest.poll();
            this.slowest.add(new Tick(start, (float) duration, gc));
        }
    }

    @Override
    public void close() {
        this.reporter.removeCallback(this);
    }

    public synchronized SlowTickStatistics toProto() {
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder()
                .setThreshold(THRESHOLD)
                .setTicks(this.ticks)
                .setSlowTicks(this.slowTicks)
                .setSlowTime(this.slowTime)
                .setSlowGcTime(this.slowGcTime);
        for (int i = 0; i < BUCKET_BOUNDS.length; i++) {
            proto.addBucketBounds(BUCKET_BOUNDS[i]).addBucketCounts(this.bucketCounts[i]);
        }
        List<Tick> listed = new ArrayList<>(this.slowest);
        listed.sort(Comparator.comparingInt(t -> t.start));
        for (Tick tick : listed) {
            proto.addStarts(tick.start).addDurations(tick.duration).addGcTimes(tick.gc);
        }
        return proto.build();
    }

    private static final class Tick {
        final int start;
        final float duration;
        final int gc;

        Tick(int start, float duration, int gc) {
            this.start = start;
            this.duration = duration;
            this.gc = gc;
        }
    }
}
