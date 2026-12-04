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
        assertEquals(Arrays.asList("Main.run", "Common.call"), proto.getFramesList()); // 1 of 400 is under 1%
        assertEquals(Arrays.asList(400, 399), proto.getTrees(0).getCountsList());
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
        assertEquals(SlowTickTrees.MAX_NODES, tree.getFramesCount());
        assertTrue(proto.getFramesList().contains("Call44.depth40")); // the busiest, whole
        assertTrue(!proto.getFramesList().contains("Call0.depth1")); // the least busy: no room left
        for (int i = 0; i < tree.getFramesCount(); i++) {
            assertTrue(tree.getParentOffsets(i) <= i + 1); // every call's caller came before it
        }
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
            for (int i = 0; i < SlowTickTrees.MAX_PENDING + 100; i++) {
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
        for (SlowTickTree tree : proto.getTreesList()) {
            assertTrue(tree.getFramesCount() <= SlowTickTrees.MAX_NODES);
        }
    }

    private void sampleAt(long msFromNow, String... frames) {
        this.trees.add(this.now.get() + msFromNow * MS, this.me, stack(frames), SlowTickTrees.JAVA);
    }

    private void sampleAtTime(long ms, String... frames) {
        this.trees.add(ms * MS, this.me, stack(frames), SlowTickTrees.JAVA);
    }

    private void endTick(long durationMs) {
        long start = this.now.get() / MS - 1_000; // ms since the test's profile started
        this.now.addAndGet(durationMs * MS);
        this.trees.tickEnded(durationMs, start, 1);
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
