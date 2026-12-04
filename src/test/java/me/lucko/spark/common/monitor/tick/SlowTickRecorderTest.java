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
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickStatistics;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SlowTickRecorderTest {

    private final AtomicLong now = new AtomicLong(1000);
    private final AtomicLong gc = new AtomicLong();
    private final SlowTickRecorder recorder = new SlowTickRecorder(new NoReporter(), 1000, this.now::get, this.gc::get, true);

    @Test
    public void recordsSlowTicksWithTheirGcPauses() {
        tick(20, 0);
        tick(120, 70);
        tick(49.9, 10);
        tick(60, 0);
        tick(6000, 0);

        SlowTickStatistics stats = this.recorder.toProto();

        assertEquals(5, stats.getTicks());
        assertEquals(3, stats.getSlowTicks());
        assertEquals(6180, stats.getSlowTime(), 1e-9);
        assertEquals(70, stats.getSlowGcTime(), 1e-9);
        assertEquals(Arrays.asList(1, 1, 0, 0, 0, 1), stats.getBucketCountsList());
        assertEquals(SlowTickRecorder.THRESHOLD, stats.getBucketBounds(0), 1e-9);
        assertEquals(Arrays.asList(120f, 60f, 6000f), stats.getDurationsList());
        assertEquals(Arrays.asList(70, 0, 0), stats.getGcTimesList());
        assertEquals(Arrays.asList(20L, 189L, 249L), stats.getStartsList()); // ms since the profile started
        assertEquals(0, stats.getSince());
    }

    @Test
    public void keepsTheSlowestInTheOrderTheyRan() {
        for (int i = 0; i < SlowTickRecorder.MAX_LISTED + 100; i++) {
            tick(i % 6 == 0 ? 51 : 100 + i, 0); // 100 short ones, 500 long ones
        }
        SlowTickStatistics stats = this.recorder.toProto();
        assertEquals(SlowTickRecorder.MAX_LISTED + 100, stats.getSlowTicks());
        assertEquals(SlowTickRecorder.MAX_LISTED, stats.getDurationsCount());
        assertEquals(0, stats.getDurationsList().stream().filter(d -> d == 51f).count());
        for (int i = 1; i < stats.getStartsCount(); i++) {
            assertTrue(stats.getStarts(i - 1) < stats.getStarts(i));
        }
    }

    @Test
    public void aProfileStartedDuringASlowTickCountsItFromTheStart() {
        this.recorder.onTick(120); // the profile started 10 ms before the tick ended
        assertEquals(Arrays.asList(0L), this.recorder.toProto().getStartsList());
    }

    @Test
    public void dropsTheWindowsTheProfileDrops() {
        tick(300, 0);
        this.now.addAndGet(2 * 3_600_000L);
        tick(80, 0);
        int kept = ProfilingWindowUtils.monotonicTimeToWindow(this.now.get());
        this.recorder.prune(window -> window < kept);
        SlowTickStatistics stats = this.recorder.toProto();
        assertEquals(1, stats.getSlowTicks());
        assertEquals(Arrays.asList(80f), stats.getDurationsList());
        long since = stats.getSince();
        assertTrue(since > 2 * 3_600_000L - 60_000 && since <= 2 * 3_600_000L + 300, since + "");
    }

    @Test
    public void aProfileThatKeepsEveryWindowKeepsOne() { // live-only allocation profiles never drop windows
        SlowTickRecorder recorder = new SlowTickRecorder(new NoReporter(), 1000, this.now::get, this.gc::get, false);
        for (int i = 0; i < 120; i++) {
            this.now.addAndGet(60_000);
            recorder.onTick(80);
        }
        assertEquals(1, recorder.windowCount());
        assertEquals(120, recorder.toProto().getSlowTicks());
    }

    @Test
    public void staysSmall() { // an hour of ticks all over a second
        for (int i = 0; i < 72_000; i++) {
            tick(1000 + i % 997, i % 3 == 0 ? 400 : 0);
        }
        int size = this.recorder.toProto().getSerializedSize();
        assertTrue(size < 8 * 1024, size + " bytes");
    }

    @Test
    public void listsWhatEachSlowTickDid() {
        FakeDetails details = new FakeDetails();
        SlowTickRecorder recorder = new SlowTickRecorder(new NoReporter(), 1000, this.now::get, this.gc::get, true, details);
        details.next = TickDetails.of(worlds("Overworld", 300_000_000L, "Nether", 20_000_000L), loads("Nether", 4), true);
        tick(recorder, 400);
        tick(recorder, 20); // a fast tick: not measured
        details.next = null; // measuring failed: listed without details
        tick(recorder, 90);
        details.next = TickDetails.of(worlds("Nether", 70_000_000L), loads(), false);
        tick(recorder, 100);

        SlowTickStatistics stats = recorder.toProto();
        assertEquals(3, details.captures);
        assertEquals(4, details.starts);
        assertEquals(Arrays.asList("Overworld", "Nether"), stats.getWorldsList());
        assertEquals(Arrays.asList(2, 0, 1), stats.getWorldCountsList());
        assertEquals(Arrays.asList(0, 1, 1), stats.getWorldIndexesList());
        assertEquals(Arrays.asList(300f, 20f, 70f), stats.getWorldTimesList());
        assertEquals(Arrays.asList(0f, 0f, 0f), stats.getOtherWorldTimesList());
        assertEquals(Arrays.asList(4, 0, 0), stats.getChunkLoadsList());
        assertEquals(Arrays.asList(1, -1, -1), stats.getChunkLoadWorldsList());
        assertEquals(Arrays.asList(true, false, false), stats.getSavesList());
    }

    @Test
    public void aTickThatStartedBeforeTheProfileHasNoDetails() { // its chunk loads were counted for another profile
        FakeDetails details = new FakeDetails();
        SlowTickRecorder recorder = new SlowTickRecorder(new NoReporter(), 1000, this.now::get, this.gc::get, true, details);
        details.next = TickDetails.of(worlds("Overworld", 300_000_000L), loads("Overworld", 4), false);
        this.now.addAndGet(400);
        recorder.onTick(400);
        tick(recorder, 300);
        SlowTickStatistics stats = recorder.toProto();
        assertEquals(1, details.captures);
        assertEquals(Arrays.asList(0, 1), stats.getWorldCountsList());
        assertEquals(Arrays.asList(0, 4), stats.getChunkLoadsList());
    }

    @Test
    public void sendsTheSlowTicksTreesWithTheirStarts() {

        AtomicLong nanos = new AtomicLong(5_000_000_000L);
        SlowTickTrees trees = new SlowTickTrees(nanos::get);
        this.recorder.recordTrees(trees);
        String me = Thread.currentThread().getName();
        StackTraceElement[] stack = {new StackTraceElement("Hatch", "flush", null, -1), new StackTraceElement("Main", "run", null, -1)};

        this.recorder.onTickStart();
        this.recorder.sample(nanos.get() + 10_000_000L, me, stack, SlowTickTrees.JAVA);
        this.now.addAndGet(300);
        nanos.addAndGet(300_000_000L);
        this.recorder.onTick(300);

        SlowTickStatistics stats = this.recorder.toProto();
        assertEquals(1, stats.getTreesCount());
        assertEquals(stats.getStarts(0), stats.getTrees(0).getStart()); // the reader matches them by start
        assertEquals(Arrays.asList("Main.run", "Hatch.flush"), stats.getFramesList());
        this.recorder.prune(window -> true);
        assertEquals(0, this.recorder.toProto().getTreesCount());
    }

    @Test
    public void treesAreOnlyOfListedTicks() { // a sampled 100 ms tick, then more slower ones than are listed
        AtomicLong nanos = new AtomicLong(5_000_000_000L);
        SlowTickTrees trees = new SlowTickTrees(nanos::get);
        this.recorder.recordTrees(trees);
        String me = Thread.currentThread().getName();
        StackTraceElement[] stack = {new StackTraceElement("Main", "run", null, -1)};
        this.recorder.onTickStart();
        this.recorder.sample(nanos.get() + 10_000_000L, me, stack, SlowTickTrees.JAVA);
        this.now.addAndGet(100);
        nanos.addAndGet(100_000_000L);
        this.recorder.onTick(100);
        for (int i = 0; i < SlowTickRecorder.MAX_LISTED; i++) { // their samples haven't come yet
            this.recorder.onTickStart();
            this.now.addAndGet(105);
            nanos.addAndGet(105_000_000L);
            this.recorder.onTick(105);
        }
        SlowTickStatistics stats = this.recorder.toProto();
        assertEquals(SlowTickRecorder.MAX_LISTED, stats.getStartsCount());
        assertEquals(0, stats.getTreesCount());
    }

    @Test
    public void noDetailsWithoutAProvider() {

        tick(400, 0);
        SlowTickStatistics stats = this.recorder.toProto();
        assertEquals(0, stats.getWorldCountsCount());
        assertEquals(0, stats.getSavesCount());
    }

    @Test
    public void detailsListTheSlowestWorldsAndSumTheRest() {
        TickDetails d = TickDetails.of(worlds("A", 1_000_000L, "B", 5_000_000L, "C", 2_000_000L, "D", 3_000_000L,
                "E", 500_000L), loads("A", 2, "B", 7, "C", 1), false);
        assertEquals(Arrays.asList("B", "D", "C"), Arrays.asList(d.worlds));
        assertEquals(5f, d.worldTimes[0], 1e-6);
        assertEquals(1.5f, d.otherWorldTime, 1e-6);
        assertEquals(10, d.chunkLoads);
        assertEquals("B", d.chunkLoadWorld);
        TickDetails none = TickDetails.of(worlds(), loads(), false);
        assertEquals(0, none.worlds.length);
        assertEquals(null, none.chunkLoadWorld);
    }

    @Test
    public void staysSmallWithDetails() { // an hour of slow ticks in 56 worlds, each loading chunks
        FakeDetails details = new FakeDetails();
        SlowTickRecorder recorder = new SlowTickRecorder(new NoReporter(), 1000, this.now::get, this.gc::get, true, details);
        Map<String, Long> worlds = new HashMap<>();
        for (int w = 0; w < 56; w++) {
            worlds.put("Personal World " + (180 + w), (long) (w * 1_234_567));
        }
        for (int i = 0; i < 72_000; i++) {
            worlds.put("Personal World " + (180 + i % 56), (long) i * 10_000);
            details.next = TickDetails.of(worlds, loads("Personal World " + (180 + i % 7), i % 40), i % 900 == 0);
            tick(recorder, 1000 + i % 997);
        }
        int size = recorder.toProto().getSerializedSize();
        assertTrue(size < 24 * 1024, size + " bytes");
    }

    @Test
    public void countsOnlyCollectorsThatStopTheGame() {
        assertTrue(SlowTickRecorder.pauses("G1 Young Generation"));
        assertTrue(SlowTickRecorder.pauses("G1 Old Generation"));
        assertTrue(SlowTickRecorder.pauses("ZGC Minor Pauses"));
        assertTrue(SlowTickRecorder.pauses("PS Scavenge"));
        assertFalse(SlowTickRecorder.pauses("G1 Concurrent GC"));
        assertFalse(SlowTickRecorder.pauses("ZGC Major Cycles"));
        assertFalse(SlowTickRecorder.pauses("Shenandoah Cycles"));
        assertFalse(SlowTickRecorder.pauses("ConcurrentMarkSweep"));
        assertFalse(SlowTickRecorder.pauses("ZGC"));
    }

    private void tick(SlowTickRecorder recorder, double duration) {
        recorder.onTickStart();
        this.now.addAndGet((long) duration);
        recorder.onTick(duration);
    }

    private static Map<String, Long> worlds(Object... pairs) {
        Map<String, Long> out = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], (Long) pairs[i + 1]);
        }
        return out;
    }

    private static Map<String, Integer> loads(Object... pairs) {
        Map<String, Integer> out = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((String) pairs[i], (Integer) pairs[i + 1]);
        }
        return out;
    }

    private static final class FakeDetails implements TickDetails.Provider {
        TickDetails next;
        int starts;
        int captures;

        @Override
        public void onTickStart() {
            this.starts++;
        }

        @Override
        public TickDetails capture() {
            this.captures++;
            if (this.next == null) {
                throw new IllegalStateException("measuring failed");
            }
            return this.next;
        }
    }

    private void tick(double duration, long gcPause) {
        this.recorder.onTickStart();
        this.gc.addAndGet(gcPause);
        this.now.addAndGet((long) duration);
        this.recorder.onTick(duration);
    }

    private static final class NoReporter implements TickReporter {
        @Override
        public void start() {
        }

        @Override
        public void close() {
        }

        @Override
        public void addCallback(Callback runnable) {
        }

        @Override
        public void removeCallback(Callback runnable) {
        }
    }
}
