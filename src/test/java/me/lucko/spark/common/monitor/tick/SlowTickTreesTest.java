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

import me.lucko.spark.proto.SparkSamplerProtos.SlowTickStatistics;
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickTree;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SlowTickTreesTest {
    private static final long MS = 1_000_000;

    private final AtomicLong now = new AtomicLong(1_000 * MS);
    private final SlowTickTrees trees = new SlowTickTrees(this.now::get);
    private final String me = Thread.currentThread().getName();

    @Test
    public void javaSamplesWaitForTheirTickToEnd() {
        this.trees.tickStarted();
        sampleAt(10, "Main.run", "World.tick", "Pipe.update");
        sampleAt(50, "Main.run", "World.tick", "Pipe.update");
        sampleAt(150, "Main.run", "World.tick", "Hatch.flush");
        assertEquals(0, this.trees.treeCount());
        endTick(200); // a 200 ms tick
        sampleAt(210, "Main.run", "Next.tick"); // the next tick's: waits again

        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(1, proto.getTreesCount());
        SlowTickTree tree = proto.getTrees(0);
        assertEquals(3, tree.getSamples());
        assertEquals(200f, tree.getDuration());
        assertEquals(Arrays.asList("Main.run", "World.tick", "Pipe.update", "Hatch.flush"), proto.getFramesList());
        assertEquals(Arrays.asList(0, 1, 2, 3), tree.getFramesList());
        assertEquals(Arrays.asList(1, 1, 1, 2), tree.getParentOffsetsList()); // Hatch.flush's parent: World.tick
        assertEquals(Arrays.asList(3, 3, 2, 1), tree.getCountsList());
    }

    @Test
    public void fastTicksDropTheirSamples() {
        this.trees.tickStarted();
        sampleAt(10, "Main.run");
        endTick(40);
        this.trees.tickStarted();
        sampleAt(10, "Main.run", "Late.tick");
        endTick(20); // the next tick: fast too
        assertEquals(0, this.trees.treeCount());
        this.trees.tickStarted();
        endTick(150); // slow, but its samples went with the fast ticks
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(0, proto.getTreesCount()); // a tree with no samples isn't sent
    }

    @Test
    public void asyncSamplesComeAfterTheTickEnded() {
        this.trees.tickStarted();
        endTick(300); // ran from 1000 to 1300 ms
        this.trees.tickStarted();
        endTick(30);
        sampleAtTime(1_100, "Main.run", "Slow.code"); // read from async-profiler's output later
        sampleAtTime(1_310, "Main.run", "Fast.code"); // in the fast tick: dropped
        sampleAtTime(900, "Main.run", "Before.code"); // before any tick: dropped
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(1, proto.getTreesCount());
        assertEquals(Arrays.asList("Main.run", "Slow.code"), proto.getFramesList());
    }

    @Test
    public void onlyTheTickingThreadsSamples() {
        this.trees.tickStarted();
        this.trees.add(this.now.get() + 10 * MS, "Netty Server IO #1", stack("Netty.read"), SlowTickTrees.JAVA);
        sampleAt(20, "Main.run");
        endTick(200);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(Arrays.asList("Main.run"), proto.getFramesList());
    }

    @Test
    public void keepsTheLongestTicks() {
        for (int i = 0; i < SlowTickTrees.MAX_TREES + 5; i++) {
            this.trees.tickStarted();
            sampleAt(1, "Main.run");
            endTick(i == 3 ? 5_000 : 100 + i);
        }
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_TREES, proto.getTreesCount());
        List<Float> durations = new ArrayList<>();
        for (SlowTickTree tree : proto.getTreesList()) {
            durations.add(tree.getDuration());
        }
        assertTrue(durations.contains(5_000f));
        assertTrue(!durations.contains(100f) && !durations.contains(101f), durations.toString());
        for (int i = 1; i < proto.getTreesCount(); i++) {
            assertTrue(proto.getTrees(i - 1).getStart() < proto.getTrees(i).getStart()); // in the order they ran
        }
    }

    @Test
    public void rareCallsAreLeftOut() {
        this.trees.tickStarted();
        for (int i = 0; i < 400; i++) {
            sampleAt(i + 1, "Main.run", i == 0 ? "Rare.call" : "Common.call");
        }
        endTick(1_600);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        // 1 of 400 is under 1%: its time goes to one "(smaller calls)" under its caller, not to the caller's own
        assertEquals(Arrays.asList("Main.run", "Common.call", SlowTickTrees.SMALLER_CALLS), proto.getFramesList());
        assertEquals(Arrays.asList(400, 399, 1), proto.getTrees(0).getCountsList());
        assertEquals(Arrays.asList(1, 1, 2), proto.getTrees(0).getParentOffsetsList());
    }

    @Test
    public void keepsTheBusiestCalls() { // a tree with more calls than it may send keeps those with the most samples
        this.trees.tickStarted();
        for (int i = 0; i < 45; i++) {
            for (int j = 0; j < 30 + i; j++) { // call i: 30 + i samples, 40 deep; 2340 samples, all over 1%
                String[] frames = new String[41];
                frames[0] = "Main.run";
                for (int d = 1; d < frames.length; d++) {
                    frames[d] = "Call" + i + ".depth" + d;
                }
                sampleAt(1, frames);
            }
        }
        endTick(10_000);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        SlowTickTree tree = proto.getTrees(0);
        int smaller = proto.getFramesList().indexOf(SlowTickTrees.SMALLER_CALLS);
        assertEquals(SlowTickTrees.MAX_NODES, tree.getFramesList().stream().filter(f -> f != smaller).count());
        assertTrue(proto.getFramesList().contains("Call44.depth40")); // the busiest, whole
        assertTrue(!proto.getFramesList().contains("Call0.depth1")); // the least busy: no room left
        for (int i = 0; i < tree.getFramesCount(); i++) {
            assertTrue(tree.getParentOffsets(i) <= i + 1); // every call's caller came before it
        }
    }

    @Test
    public void startupTicksDontCrowdOutLaterOnes() { // a background profile that later drops its first windows
        for (int i = 0; i < SlowTickTrees.MAX_TREES; i++) {
            this.trees.tickStarted();
            sampleAt(1, "Startup.run");
            endTick(5_000, 1);
        }
        for (int i = 0; i < SlowTickTrees.MAX_TREES; i++) {
            this.trees.tickStarted();
            sampleAt(1, "Later.run");
            endTick(300 + i, 2);
        }
        this.trees.prune(window -> window < 2);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_TREES, proto.getTreesCount());
        assertEquals(Arrays.asList("Later.run"), proto.getFramesList());
    }

    @Test
    public void ticksWithEnoughLongerOnesAfterThemGo() {
        for (int i = 0; i < 200; i++) {
            this.trees.tickStarted();
            sampleAt(1, "Main.run");
            endTick(i % 2 == 0 ? 150 : 1_000 + i, 1 + i / 10); // short ones never make the top 20 of what follows
        }
        // the long ones: those of the last window, then at most 20 earlier ones that each window from theirs on needs
        assertTrue(this.trees.treeCount() <= 2 * SlowTickTrees.MAX_TREES, this.trees.treeCount() + " trees");
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        for (SlowTickTree tree : proto.getTreesList()) {
            assertTrue(tree.getDuration() >= 1_000 + 200 - 2 * SlowTickTrees.MAX_TREES, tree.getDuration() + " ms");
        }
    }

    @Test
    public void rollingProfilesKeepTheLongestOfTheWindowsLeft() { // each tick shorter than all before: none outranked
        for (int window = 1; window <= 4; window++) {
            for (int i = 0; i < SlowTickTrees.MAX_TREES; i++) {
                this.trees.tickStarted();
                sampleAt(1, "Main.run");
                endTick(10_000 - window * 100 - i, window);
            }
        }
        assertEquals(4 * SlowTickTrees.MAX_TREES, this.trees.treeCount()); // at most MAX_TREES a window
        this.trees.prune(window -> window < 4);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_TREES, proto.getTreesCount());
        for (SlowTickTree tree : proto.getTreesList()) {
            assertTrue(tree.getDuration() <= 10_000 - 400, tree.getDuration() + " ms"); // all of window 4
        }
    }

    @Test
    public void aLateCallbackStillGetsTheTicksOwnSamples() { // the tick's end is told 100 ms after it ended
        this.trees.tickStarted();
        long start = this.now.get();
        sampleAt(140, "Main.run", "In.tick");
        sampleAt(200, "Main.run", "After.tick");
        this.now.addAndGet(250 * MS);
        this.trees.tickEnded(start, start + 150 * MS, 150, 0, 1);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(Arrays.asList("Main.run", "In.tick"), proto.getFramesList());
    }

    @Test
    public void lateSamplesHaveTheSameLimit() { // async-profiler's come after the tick ended
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(20_000);
        for (int i = 0; i < 2 * SlowTickTrees.MAX_SAMPLES; i++) {
            this.trees.add(start + (i * 4 + 1) * MS, this.me, stack("Main.run"), SlowTickTrees.JAVA);
        }
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_SAMPLES, proto.getTrees(0).getSamples());
        assertEquals(SlowTickTrees.MAX_SAMPLES * 4 + 1, proto.getTrees(0).getCovered(), 0.01);
    }

    @Test
    public void lateSamplesOutOfOrderCoverUpToTheFirstLeftOut() {
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(20_000);
        this.trees.add(start + 15_000 * MS, this.me, stack("Main.run"), SlowTickTrees.JAVA, SlowTickTrees.MAX_SAMPLES - 1);
        this.trees.add(start + 9_000 * MS, this.me, stack("Main.run"), SlowTickTrees.JAVA, 3); // 1 fits
        this.trees.add(start + 12_000 * MS, this.me, stack("Main.run"), SlowTickTrees.JAVA);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_SAMPLES, proto.getTrees(0).getSamples());
        assertEquals(9_004, proto.getTrees(0).getCovered(), 0.01); // the batch's first sample left out: 1 in, 4 ms each
    }

    @Test
    public void aBatchPastTheLimitCoversWhatItsFirstSamplesDid() { // a batch's time is its first sample's
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(20_000);
        for (int i = 0; i < 3; i++) {
            this.trees.add(start + i * 4_000 * MS, this.me, stack("Main.run", "Lock.park"), SlowTickTrees.JAVA, 1_000);
        }
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(SlowTickTrees.MAX_SAMPLES, proto.getTrees(0).getSamples());
        assertEquals(10_000, proto.getTrees(0).getCovered(), 0.01);
    }

    @Test
    public void ticksWhoseSamplesHaventComeDontPushOutThoseThatHave() { // async-profiler's come a minute later
        this.trees.tickStarted();
        long sampled = this.now.get();
        endTick(200);
        this.trees.add(sampled + 10 * MS, this.me, stack("Main.run", "First.tick"), SlowTickTrees.JAVA);
        List<Long> starts = new ArrayList<>();
        for (int i = 0; i < SlowTickTrees.MAX_TREES; i++) {
            this.trees.tickStarted();
            starts.add(this.now.get());
            endTick(300);
        }
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(1, proto.getTreesCount()); // a live export: the others' samples are still in async-profiler
        assertEquals(200f, proto.getTrees(0).getDuration());

        for (long start : starts) {
            this.trees.add(start + 10 * MS, this.me, stack("Main.run", "Later.tick"), SlowTickTrees.JAVA);
        }
        this.trees.export(proto.clear());
        assertEquals(SlowTickTrees.MAX_TREES, proto.getTreesCount());
        assertEquals(SlowTickTrees.MAX_TREES, this.trees.treeCount()); // the 200 ms one is outranked now
    }

    @Test
    public void treesWithoutSamplesGoOnceAllCame() {
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(200);
        assertEquals(1, this.trees.treeCount());
        this.trees.samplesUntil(start + 150 * MS); // the tick hadn't ended: its samples can still come
        assertEquals(1, this.trees.treeCount());
        this.trees.samplesUntil(this.now.get());
        assertEquals(0, this.trees.treeCount());
    }

    @Test
    public void aCompleteTreeKeepsTheCallsItSends() { // counted from all its samples: a call with 2 of 170 stays
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(1_000);
        for (int i = 0; i < 170; i++) {
            String call = i == 0 || i == 169 ? "Twice.call" : "Rare" + i + ".call";
            this.trees.add(start + (i + 1) * MS, this.me, stack("Main.run", call, call + "ee"), SlowTickTrees.JAVA);
        }
        this.trees.samplesUntil(this.now.get());
        assertEquals(3, this.trees.storedNodes()); // Main.run, Twice.call and its callee
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(Arrays.asList("Main.run", "Twice.call", "Twice.callee", SlowTickTrees.SMALLER_CALLS), proto.getFramesList());
        assertEquals(Arrays.asList(170, 2, 2, 168), proto.getTrees(0).getCountsList());
    }

    @Test
    public void bigTreesKeepTheirBusiestCalls() { // once complete, the rare calls go and the busy stay whole
        this.trees.tickStarted();
        long start = this.now.get();
        endTick(20_000);
        for (int i = 0; i < SlowTickTrees.MAX_SAMPLES; i++) {
            String[] frames = i % 2 == 0
                    ? new String[]{"Main.run", "Busy.tick", "Busy.work"}
                    : new String[]{"Main.run", "Rare" + i + ".a", "Rare" + i + ".b", "Rare" + i + ".c"};
            this.trees.add(start + (i + 1) * MS, this.me, stack(frames), SlowTickTrees.JAVA);
        }
        this.trees.samplesUntil(this.now.get());
        assertEquals(3, this.trees.storedNodes());
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();

        this.trees.export(proto);
        assertEquals(Arrays.asList("Main.run", "Busy.tick", "Busy.work", SlowTickTrees.SMALLER_CALLS), proto.getFramesList());
        assertEquals(Arrays.asList(2500, 1250, 1250, 1250), proto.getTrees(0).getCountsList());
    }

    @Test
    public void aTickTooLongForAllItsSamplesSaysWhatTheyCover() {
        this.trees.tickStarted();
        for (int i = 0; i < SlowTickTrees.MAX_SAMPLES + 500; i++) {
            sampleAt(i * 4 + 1, "Main.run");
        }
        endTick(20_000);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        SlowTickTree tree = proto.getTrees(0);
        assertEquals(SlowTickTrees.MAX_SAMPLES, tree.getSamples());
        assertEquals(SlowTickTrees.MAX_SAMPLES * 4 + 1, tree.getCovered(), 0.01); // up to the first sample left out

        this.trees.tickStarted();
        sampleAt(1, "Main.run");
        endTick(10_000); // the next tick has room again
        this.trees.export(proto.clear());
        assertEquals(0f, proto.getTrees(1).getCovered());
    }

    @Test
    public void batchedSamplesCountForAll() { // async-profiler's wall clock samples a waiting thread in batches
        this.trees.tickStarted();
        endTick(300);
        this.trees.add(1_100 * MS, this.me, stack("Main.run", "Lock.park"), SlowTickTrees.JAVA, 9);
        this.trees.add(1_200 * MS, this.me, stack("Main.run", "Work.run"), SlowTickTrees.JAVA, 1);
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        assertEquals(10, proto.getTrees(0).getSamples());
        assertEquals(Arrays.asList(10, 9, 1), proto.getTrees(0).getCountsList());
    }

    @Test
    public void droppedWindowsDropTheirTrees() {
        this.trees.tickStarted();
        sampleAt(10, "Main.run");
        this.now.addAndGet(200 * MS);
        this.trees.tickEnded(200, 0, 7);
        this.trees.tickStarted();
        sampleAt(10, "Main.run");
        this.now.addAndGet(200 * MS);
        this.trees.tickEnded(200, 200, 8);
        this.trees.prune(window -> window < 8);
        assertEquals(1, this.trees.treeCount());
    }

    @Test
    public void staysSmall() { // 20 ticks of 10 s, each sample a different deep stack
        for (int t = 0; t < SlowTickTrees.MAX_TREES; t++) {
            this.trees.tickStarted();
            for (int i = 0; i < SlowTickTrees.MAX_SAMPLES + 100; i++) {

                String[] frames = new String[80];
                for (int d = 0; d < frames.length; d++) {
                    frames[d] = d < 40 ? "net.minecraft.server.Common" + d + ".run" : "gregtech.Machine" + (i * 7 + d) % 97 + ".tick" + d;
                }
                this.trees.add(this.now.get() + (i + 1) * 4 * MS, this.me, stack(frames), SlowTickTrees.JAVA);
            }
            endTick(10_000);
        }
        SlowTickStatistics.Builder proto = SlowTickStatistics.newBuilder();
        this.trees.export(proto);
        int size = proto.build().getSerializedSize();
        assertTrue(size < 128 * 1024, size + " bytes");
        int smaller = proto.getFramesList().indexOf(SlowTickTrees.SMALLER_CALLS);
        for (SlowTickTree tree : proto.getTreesList()) {
            assertTrue(tree.getFramesList().stream().filter(f -> f != smaller).count() <= SlowTickTrees.MAX_NODES);
        }
    }

    private void sampleAt(long msFromNow, String... frames) {
        this.trees.add(this.now.get() + msFromNow * MS, this.me, stack(frames), SlowTickTrees.JAVA);
    }

    private void sampleAtTime(long ms, String... frames) {
        this.trees.add(ms * MS, this.me, stack(frames), SlowTickTrees.JAVA);
    }

    private void endTick(long durationMs) {
        endTick(durationMs, 1);
    }

    private void endTick(long durationMs, int window) {
        long start = this.now.get() / MS - 1_000; // ms since the test's profile started
        this.now.addAndGet(durationMs * MS);
        this.trees.tickEnded(durationMs, start, window);
    }

    /** Frames given root first, as a stack trace has them the other way round. */
    private static StackTraceElement[] stack(String... frames) {
        StackTraceElement[] out = new StackTraceElement[frames.length];
        for (int i = 0; i < frames.length; i++) {
            String frame = frames[frames.length - 1 - i];
            int dot = frame.lastIndexOf('.');
            out[i] = new StackTraceElement(frame.substring(0, dot), frame.substring(dot + 1), null, -1);
        }
        return out;
    }
}
