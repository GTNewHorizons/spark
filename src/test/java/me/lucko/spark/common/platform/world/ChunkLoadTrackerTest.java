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
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ChunkLoadTrackerTest {

    private final AtomicLong now = new AtomicLong();
    private final ChunkLoadTracker tracker = new ChunkLoadTracker(this.now::get);

    @Test
    public void countsEachTicksLoadsByDimension() {
        this.tracker.onLoad(0, "Overworld", 1, 1, () -> "x"); // no profile running: not counted
        assertTrue(this.tracker.tickLoads().isEmpty());
        this.tracker.startSession();
        this.tracker.startTick();
        this.tracker.onLoad(0, "Overworld", 1, 1, () -> "x");
        this.tracker.onLoad(-1, "Nether", 2, 2, () -> "x");
        this.tracker.onLoad(-1, "Nether", 3, 2, () -> "x");
        this.tracker.onLoad(42, "Overworld", 3, 2, () -> "x"); // a second world of the overworld's kind
        assertEquals(1, (int) this.tracker.tickLoads().get(0));
        assertEquals(2, (int) this.tracker.tickLoads().get(-1));
        assertEquals(1, (int) this.tracker.tickLoads().get(42));

        this.tracker.startTick();
        assertTrue(this.tracker.tickLoads().isEmpty());
    }

    @Test
    public void causeIsTheFirstFrameOutsideChunkLoading() {
        StackTraceElement[] stack = {
                frame("java.lang.Thread", "getStackTrace"),
                frame("me.lucko.spark.forge.Forge1710ChunkLoadListener", "onLoad"),
                frame("cpw.mods.fml.common.eventhandler.ASMEventHandler_12_Listener_onLoad_Load", "invoke"),
                frame("net.minecraft.world.chunk.Chunk", "onChunkLoad"),
                frame("net.minecraft.world.gen.ChunkProviderServer", "loadChunk"),
                frame("net.minecraft.world.World", "getTileEntity"),
                frame("appeng.parts.misc.PartStorageBus", "onNeighborChanged"),
                frame("net.minecraft.world.WorldServer", "tick"),
        };
        assertEquals("appeng.parts.misc.PartStorageBus.onNeighborChanged", ChunkLoadTracker.cause(stack));
        assertEquals(ChunkLoadTracker.UNKNOWN, ChunkLoadTracker.cause(Arrays.copyOf(stack, 6)));
    }

    @Test
    public void reloadsFromDiskNameWhatAskedForTheChunk() { // a chunk already saved goes through Forge's chunk IO
        StackTraceElement[] sync = {
                frame("me.lucko.spark.forge.Forge1710ChunkLoadListener", "onLoad"),
                frame("net.minecraft.world.chunk.Chunk", "onChunkLoad"),
                frame("net.minecraftforge.common.chunkio.ChunkIOProvider", "callStage2"),
                frame("net.minecraftforge.common.util.AsynchronousExecutor", "skipQueue"),
                frame("net.minecraftforge.common.util.AsynchronousExecutor", "getSkipQueue"),
                frame("net.minecraftforge.common.chunkio.ChunkIOExecutor", "syncChunkLoad"),
                frame("net.minecraft.world.gen.ChunkProviderServer", "loadChunk"),
                frame("net.minecraft.world.gen.ChunkProviderServer", "provideChunk"),
                frame("net.minecraft.world.World", "getChunkFromChunkCoords"),
                frame("appeng.parts.misc.PartStorageBus", "onNeighborChanged"),
                frame("net.minecraft.server.MinecraftServer", "updateTimeLightAndEntities"),
        };
        assertEquals("appeng.parts.misc.PartStorageBus.onNeighborChanged", ChunkLoadTracker.cause(sync));
        StackTraceElement[] queued = { // a player's: queued, then finished from the tick loop
                frame("net.minecraft.world.chunk.Chunk", "onChunkLoad"),
                frame("net.minecraftforge.common.chunkio.ChunkIOProvider", "callStage2"),
                frame("net.minecraftforge.common.util.AsynchronousExecutor$Task", "finish"),
                frame("net.minecraftforge.common.util.AsynchronousExecutor", "finishActive"),
                frame("net.minecraftforge.common.chunkio.ChunkIOExecutor", "tick"),
                frame("net.minecraft.server.MinecraftServer", "updateTimeLightAndEntities"),
                frame("net.minecraft.server.MinecraftServer", "tick"),
        };
        assertEquals(ChunkLoadTracker.QUEUED, ChunkLoadTracker.cause(queued));
    }

    @Test
    public void listsChurningChunksWithTheirCauses() {
        ChunkLoadTracker.Session session = this.tracker.startSession();
        for (int i = 0; i < 6; i++) {
            load(0, 3, -2, i % 3 == 0 ? "a.Storage.scan" : "b.Cable.update");
            this.tracker.onUnload(0, "Overworld", 3, -2);
        }
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(-1, 7, 7, "a.Storage.scan");
        }
        load(0, 100, 100, "player");
        load(0, 100, 100, "player");

        ChunkLoadStatistics stats = session.toProto();

        assertEquals(12, stats.getLoads());
        assertEquals(6, stats.getUnloads());
        assertEquals(2, stats.getChurningChunks());
        assertEquals("Overworld", stats.getWorlds(0).getName());
        assertEquals(-1, stats.getWorlds(1).getDimension());
        ChunkLoadStatistics.Chunk first = stats.getChunks(0);
        assertEquals(0, first.getWorld());
        assertEquals(3, first.getX());
        assertEquals(-2, first.getZ());
        assertEquals(6, first.getLoads());
        assertEquals(6, first.getUnloads());
        // the first load has no cause: loaded once is normal; the 2nd to 6th are b, b, a, b, b
        assertEquals("b.Cable.update", stats.getCauses(first.getCauses(0)));
        assertEquals(Arrays.asList(4, 1), first.getCauseCountsList());
        assertEquals(1, stats.getChunks(1).getWorld());
        assertEquals("a.Storage.scan", stats.getCauses(stats.getChunks(1).getCauses(0)));
    }

    @Test
    public void unloadCauseIsWhatQueuedTheUnload() {
        StackTraceElement[] stack = {
                frame("java.lang.Thread", "getStackTrace"),
                frame("me.lucko.spark.common.platform.world.FastutilUnloadQueue", "add"),
                frame("it.unimi.dsi.fastutil.longs.AbstractLongCollection", "add"),
                frame("net.minecraft.world.gen.ChunkProviderServer", "func_73241_b"),
                frame("net.minecraft.world.WorldServer", "func_73044_a"),
                frame("net.minecraft.server.MinecraftServer", "func_71217_p"),
        };
        assertEquals("net.minecraft.world.WorldServer.func_73044_a", ChunkLoadTracker.unloadCause(stack));
        assertEquals(ChunkLoadTracker.UNKNOWN, ChunkLoadTracker.unloadCause(Arrays.copyOf(stack, 4)));
    }

    @Test
    public void listsWhatQueuedTheUnloadsOfChunksLoadedTwiceOrMore() {
        ChunkLoadTracker.Session session = this.tracker.startSession();
        this.tracker.onUnloadQueued(0, 3, -2, () -> "never.Loaded.chunk");
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, 3, -2, "b.Cable.update");
            this.tracker.onUnloadQueued(0, 3, -2, () -> "a.Save.unload"); // the first, after one load, isn't sampled
            this.tracker.onUnload(0, "Overworld", 3, -2);
        }
        this.tracker.onUnloadQueued(5, 3, -2, () -> "other.World.unload");

        ChunkLoadStatistics stats = session.toProto();
        ChunkLoadStatistics.Chunk chunk = stats.getChunks(0);
        assertEquals("b.Cable.update", stats.getCauses(chunk.getCauses(0)));
        assertEquals(1, chunk.getUnloadCausesCount());
        assertEquals("a.Save.unload", stats.getCauses(chunk.getUnloadCauses(0)));
        assertEquals(Arrays.asList(ChunkLoadTracker.MIN_LOADS - 1), chunk.getUnloadCauseCountsList());
        assertEquals(2, stats.getCausesCount());
    }

    @Test
    public void walksTheStackALimitedNumberOfTimesASecond() {
        ChunkLoadTracker.Session session = this.tracker.startSession();
        AtomicInteger walks = new AtomicInteger();
        int perBucket = ChunkLoadTracker.CAUSES_PER_SECOND / 10;
        for (int i = 0; i < ChunkLoadTracker.CAUSES_PER_SECOND + 50; i++) { // all in one tick
            this.tracker.onLoad(0, "Overworld", 0, 0, () -> "c" + walks.incrementAndGet());
        }
        assertEquals(perBucket, walks.get());
        for (int bucket = 0; bucket < 10; bucket++) {
            this.now.addAndGet(ChunkLoadTracker.CAUSE_BUCKET_NANOS);
            for (int i = 0; i < 50; i++) {
                this.tracker.onLoad(0, "Overworld", 0, 0, () -> "c" + walks.incrementAndGet());
            }
        }
        assertEquals(11 * perBucket, walks.get()); // 100 a second
        assertEquals(ChunkLoadTracker.CAUSES_PER_SECOND + 550, session.toProto().getChunks(0).getLoads());
    }

    @Test
    public void countsStartOverEveryHourOfKeptHistory() {
        ChunkLoadTracker.Session session = this.tracker.startSession(100, 1_000);
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, 1, 1, "first.Hour.load");
        }
        session.rotate(159, 3_540_000); // not an hour of windows yet
        load(0, 1, 1, "first.Hour.load");
        session.rotate(160, 3_601_000);
        load(0, 1, 1, "second.Hour.load");
        ChunkLoadStatistics stats = session.toProto();
        assertEquals(6, stats.getChunks(0).getLoads()); // both hours
        assertEquals(0, stats.getSince());

        session.rotate(220, 7_201_000);
        load(0, 1, 1, "third.Hour.load");
        stats = session.toProto();
        assertEquals(2, stats.getLoads()); // the first hour is gone
        assertEquals(3_600_000, stats.getSince());
        assertEquals(0, stats.getChurningChunks());
    }

    @Test
    public void startingOverEndsSaturation() {
        ChunkLoadTracker.Session session = this.tracker.startSession(0, 0);
        for (int x = 0; x < ChunkLoadTracker.MAX_TRACKED; x++) {
            load(0, x, 0, "a");
            load(0, x, 0, "a");
        }
        load(0, 0, 5, "a");
        assertEquals(1, session.toProto().getUntrackedLoads());
        session.rotate(60, 3_600_000);
        session.rotate(120, 7_200_000);
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, 0, 5, "new.Machine.scan");
        }
        ChunkLoadStatistics stats = session.toProto();
        assertEquals(0, stats.getUntrackedLoads());
        assertEquals(5, stats.getChunks(0).getZ());
    }

    @Test
    public void eachProfileCountsInItsOwnSession() {
        load(0, 0, 0, "x"); // no profile running
        ChunkLoadTracker.Session first = this.tracker.startSession();
        load(0, 0, 0, "x");
        ChunkLoadTracker.Session second = this.tracker.startSession(); // e.g. the background profiler restarting
        load(0, 0, 0, "x");
        first.close(); // doesn't stop the second
        load(0, 0, 0, "x");
        second.close();
        load(0, 0, 0, "x");

        assertEquals(1, first.toProto().getLoads());
        assertEquals(2, second.toProto().getLoads());
    }

    @Test
    public void dropsChunksLoadedOnceWhenFull() {
        ChunkLoadTracker.Session session = this.tracker.startSession();
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, -1, -1, "farm");
        }
        for (int x = 0; x < ChunkLoadTracker.MAX_TRACKED + 10; x++) {
            load(0, x, 0, "explorer"); // world generation: every chunk once
        }
        ChunkLoadStatistics stats = session.toProto();
        assertEquals(ChunkLoadTracker.MAX_TRACKED - 1, stats.getUntrackedLoads()); // the dropped loads
        assertEquals(1, stats.getChurningChunks());
        assertEquals(-1, stats.getChunks(0).getX());

        ChunkLoadTracker.Session busy = this.tracker.startSession();
        for (int x = 0; x < ChunkLoadTracker.MAX_TRACKED; x++) {
            load(0, x, 1, "a");
            load(0, x, 1, "a"); // all loaded twice: nothing to drop
        }
        load(0, 0, 2, "a");
        load(0, 1, 2, "a");
        assertEquals(2, busy.toProto().getUntrackedLoads());
    }

    @Test
    public void aChunkDroppedWhenFullStartsOverAndItsLoadsCountAsUntracked() {
        ChunkLoadTracker.Session session = this.tracker.startSession();
        load(0, -5, -5, "a");
        for (int x = 0; x < ChunkLoadTracker.MAX_TRACKED; x++) {
            load(0, x, 0, "explorer");
        }
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS - 1; i++) {
            load(0, -5, -5, "a");
        }
        ChunkLoadStatistics stats = session.toProto();
        assertEquals(ChunkLoadTracker.MAX_TRACKED, stats.getUntrackedLoads());
        assertEquals(0, stats.getChurningChunks());
        assertEquals(ChunkLoadTracker.MAX_TRACKED + ChunkLoadTracker.MIN_LOADS, stats.getLoads());
    }

    @Test
    public void unloadsAfterTheCountsStartOverStayWithTheChunk() {
        ChunkLoadTracker.Session session = this.tracker.startSession(100, 1_000);
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, 2, 2, "b.Cable.update");
        }
        session.rotate(160, 3_601_000);
        this.tracker.onUnloadQueued(0, 2, 2, () -> "a.Save.unload");
        this.tracker.onUnload(0, "Overworld", 2, 2);
        this.tracker.onUnload(0, "Overworld", 9, 9); // never loaded

        ChunkLoadStatistics stats = session.toProto();
        ChunkLoadStatistics.Chunk chunk = stats.getChunks(0);
        assertEquals(2, stats.getUnloads());
        assertEquals(1, chunk.getUnloads());
        assertEquals("a.Save.unload", stats.getCauses(chunk.getUnloadCauses(0)));
    }

    @Test
    public void makingRoomKeepsChunksLoadedBeforeTheCountsStartedOver() {
        ChunkLoadTracker.Session session = this.tracker.startSession(100, 1_000);
        for (int i = 0; i < ChunkLoadTracker.MIN_LOADS; i++) {
            load(0, 2, 2, "b.Cable.update");
        }
        session.rotate(160, 3_601_000);
        this.tracker.onUnloadQueued(0, 2, 2, () -> "a.Save.unload");
        this.tracker.onUnload(0, "Overworld", 2, 2);
        for (int x = 0; x < ChunkLoadTracker.MAX_TRACKED; x++) {
            load(0, x, 0, "explorer");
        }

        ChunkLoadStatistics stats = session.toProto();
        ChunkLoadStatistics.Chunk chunk = stats.getChunks(0);
        assertEquals(2, chunk.getX());
        assertEquals(1, chunk.getUnloads());
        assertEquals("a.Save.unload", stats.getCauses(chunk.getUnloadCauses(0)));
        assertEquals(ChunkLoadTracker.MAX_TRACKED - 1, stats.getUntrackedLoads());
    }

    @Test
    public void staysSmall() { // 1000 churning chunks, each with its own causes
        ChunkLoadTracker.Session session = this.tracker.startSession();
        for (int c = 0; c < 1000; c++) {
            for (int i = 0; i < 20; i++) {
                load(c % 5, c, c, "com.example.somemod.common.parts.automation.PartStorageBusAdvanced" + c + ".method" + (i % 7));
                this.now.addAndGet(20_000_000L);
            }
        }
        ChunkLoadStatistics stats = session.toProto();
        assertEquals(ChunkLoadTracker.MAX_LISTED, stats.getChunksCount());
        stats.getChunksList().forEach(c -> assertEquals(ChunkLoadTracker.MAX_LISTED_CAUSES, c.getCausesCount()));
        int size = stats.getSerializedSize();
        assertTrue(size < 16 * 1024, size + " bytes"); // worst case: every listed cause different
    }

    private void load(int dimension, int x, int z, String cause) {
        this.tracker.onLoad(dimension, dimension == 0 ? "Overworld" : "DIM" + dimension, x, z, () -> cause);
    }

    private static StackTraceElement frame(String cls, String method) {
        return new StackTraceElement(cls, method, null, -1);
    }
}
