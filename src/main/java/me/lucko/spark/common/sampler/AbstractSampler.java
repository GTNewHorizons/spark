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

package me.lucko.spark.common.sampler;

import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.command.sender.CommandSender;
import me.lucko.spark.common.monitor.memory.GarbageCollectorStatistics;
import me.lucko.spark.common.monitor.tick.SlowTickRecorder;
import me.lucko.spark.common.monitor.tick.SlowTickTrees;
import me.lucko.spark.common.platform.SparkMetadata;
import me.lucko.spark.common.platform.world.ChunkLoadTracker;
import me.lucko.spark.common.sampler.aggregator.DataAggregator;
import me.lucko.spark.common.sampler.node.ThreadNode;
import me.lucko.spark.common.sampler.node.exporter.NodeExporter;
import me.lucko.spark.common.sampler.source.ClassSourceLookup;
import me.lucko.spark.common.sampler.source.ClassSourceVisitor;
import me.lucko.spark.common.sampler.window.ProfilingWindowUtils;
import me.lucko.spark.common.sampler.window.ProtoTimeEncoder;
import me.lucko.spark.common.sampler.window.WindowStatisticsCollector;
import me.lucko.spark.common.util.TimeUtil;
import me.lucko.spark.common.util.classfinder.ClassFinder;
import me.lucko.spark.common.ws.SamplerViewerSocket;
import me.lucko.spark.common.ws.ViewerSocket;
import me.lucko.spark.proto.SparkProtos;
import me.lucko.spark.proto.SparkSamplerProtos.SamplerData;
import me.lucko.spark.proto.SparkSamplerProtos.SamplerMetadata;

import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
import java.util.logging.Level;

/**
 * Base implementation class for {@link Sampler}s.
 */
public abstract class AbstractSampler implements Sampler {

    /** The spark platform instance */
    protected final SparkPlatform platform;

    /** The interval to wait between sampling, in microseconds */
    protected final int interval;

    /** The instance used to generate thread information for use in sampling */
    protected final ThreadDumper threadDumper;

    /** The time when sampling first began */
    protected long startTime = -1;

    /** The unix timestamp (in millis) when this sampler should automatically complete. */
    protected final long autoEndTime; // -1 for nothing

    /** If the sampler is running in the background */
    protected boolean background;

    /** Collects statistics for each window in the sample */
    protected final WindowStatisticsCollector windowStatisticsCollector;

    /** A future to encapsulate the completion of this sampler instance */
    protected final CompletableFuture<Sampler> future = new CompletableFuture<>();

    /** The garbage collector statistics when profiling started */
    protected Map<String, GarbageCollectorStatistics> initialGcStats;

    /** Set by the first {@link #stop}: a timeout and a stop command can race */
    private final AtomicBoolean stopped = new AtomicBoolean(false);

    /** GTNH: chunk loads while this sampler runs, null if the platform doesn't report them */
    private ChunkLoadTracker.Session chunkLoads;
    private volatile SlowTickRecorder slowTicks;

    /** A set of viewer sockets linked to the sampler */
    protected List<SamplerViewerSocket> viewerSockets = new CopyOnWriteArrayList<>();

    protected AbstractSampler(SparkPlatform platform, SamplerSettings settings) {
        this.platform = platform;
        this.interval = settings.interval();
        this.threadDumper = settings.threadDumper();
        this.autoEndTime = settings.autoEndTime();
        this.background = settings.runningInBackground();
        this.windowStatisticsCollector = new WindowStatisticsCollector(platform);
    }

    @Override
    public long getStartTime() {
        if (this.startTime == -1) {
            throw new IllegalStateException("Not yet started");
        }
        return this.startTime;
    }

    @Override
    public long getAutoEndTime() {
        return this.autoEndTime;
    }

    @Override
    public boolean isRunningInBackground() {
        return this.background;
    }

    @Override
    public CompletableFuture<Sampler> getFuture() {
        return this.future;
    }

    protected void recordInitialGcStats() {
        this.initialGcStats = GarbageCollectorStatistics.pollStats();
    }

    protected Map<String, GarbageCollectorStatistics> getInitialGcStats() {
        return this.initialGcStats;
    }

    @Override
    public Map<Integer, SparkProtos.WindowStatistics> exportWindowStatistics() {
        return this.windowStatisticsCollector.export();
    }

    @Override
    public void start() {
        this.startTime = TimeUtil.monotonicCurrentTimeMillis();
    }

    /**
     * GTNH: starts counting chunk loads and slow ticks. Subclasses call this last in {@link #start}, once nothing
     * else can fail, so a failed start leaves nothing registered.
     */
    protected void startSparkNHData() {
        ChunkLoadTracker chunkLoadTracker = this.platform.getPlugin().getChunkLoadTracker();
        if (chunkLoadTracker != null) {
            this.chunkLoads = chunkLoadTracker.startSession(ProfilingWindowUtils.monotonicTimeToWindow(this.startTime), this.startTime);
        }
        if (this.platform.getTickReporter() != null) {
            SlowTickRecorder slowTicks = SlowTickRecorder.start(this.platform.getTickReporter(), this.startTime, rotatesWindows(),
                    this.platform.getPlugin().getTickDetailsProvider());
            if (sendsSlowTickSamples()) {
                slowTicks.recordTrees(new SlowTickTrees(System::nanoTime, this.interval * 1000L));
            }
            this.slowTicks = slowTicks;
        }
    }

    /**
     * GTNH: true if this sampler gives its execution samples to {@link #recordSlowTickSample}, for the slow ticks' call
     * trees.
     */
    protected boolean sendsSlowTickSamples() {
        return false;
    }

    /**
     * GTNH: a sample for the slow ticks' call trees.
     *
     * @param nanos when it was taken, {@link System#nanoTime()}
     */
    protected <T> void recordSlowTickSample(long nanos, String thread, T[] stack, SlowTickTrees.Frames<T> frames) {
        recordSlowTickSample(nanos, thread, stack, frames, 1);
    }

    /** @param weight how many samples it stands for */
    protected <T> void recordSlowTickSample(long nanos, String thread, T[] stack, SlowTickTrees.Frames<T> frames, int weight) {
        SlowTickRecorder slowTicks = this.slowTicks;
        if (slowTicks != null) {
            slowTicks.sample(nanos, thread, stack, frames, weight);
        }
    }

    /**
     * GTNH: every sample taken before this time was given to {@link #recordSlowTickSample}.
     *
     * @param nanos {@link System#nanoTime()}
     */
    protected void slowTickSamplesUntil(long nanos) {
        SlowTickRecorder slowTicks = this.slowTicks;
        if (slowTicks != null) {
            slowTicks.samplesUntil(nanos);
        }
    }

    /**
     * GTNH: false for a profile that keeps every window
, which never calls {@link #pruneSparkNHData}.
     */
    protected boolean rotatesWindows() {
        return true;
    }

    /**
     * GTNH: drops chunk load and slow tick counts along with the windows the profile drops.
     *
     * @param predicate true for the windows dropped
     * @param window the new window
     */
    protected void pruneSparkNHData(IntPredicate predicate, int window) {
        if (this.slowTicks != null) {
            this.slowTicks.prune(predicate);
        }
        if (this.chunkLoads != null) {
            this.chunkLoads.rotate(window, TimeUtil.monotonicCurrentTimeMillis());
        }
    }

    /**
     * Subclasses call this first in {@link #stop} and return if it is false.
     *
     * @return true for the first call only
     */
    protected boolean markStopped() {
        return this.stopped.compareAndSet(false, true);
    }

    @Override
    public void stop(boolean cancelled) {
        this.windowStatisticsCollector.stop();
        if (this.chunkLoads != null) {
            this.chunkLoads.close();
        }
        if (this.slowTicks != null) {
            this.slowTicks.close();
        }
        for (SamplerViewerSocket viewerSocket : this.viewerSockets) {
            viewerSocket.processSamplerStopped(this);
        }
    }

    @Override
    public void attachSocket(SamplerViewerSocket socket) {
        this.viewerSockets.add(socket);
    }

    @Override
    public Collection<SamplerViewerSocket> getAttachedSockets() {
        return this.viewerSockets;
    }

    protected void processWindowRotate() {
        this.viewerSockets.removeIf(socket -> {
            if (!socket.isOpen()) {
                return true;
            }

            socket.processWindowRotate(this);
            return false;
        });
    }

    protected void sendStatisticsToSocket() {
        try {
            this.viewerSockets.removeIf(socket -> !socket.isOpen());
            if (this.viewerSockets.isEmpty()) {
                return;
            }

            SparkProtos.PlatformStatistics platform = this.platform.getStatisticsProvider().getPlatformStatistics(getInitialGcStats(), false);
            SparkProtos.SystemStatistics system = this.platform.getStatisticsProvider().getSystemStatistics();
            SparkProtos.Metrics metrics = this.platform.getMetrics().exportProto();

            for (ViewerSocket viewerSocket : this.viewerSockets) {
                viewerSocket.sendUpdatedStatistics(platform, system, metrics);
            }
        } catch (Exception e) {
            this.platform.getPlugin().log(Level.WARNING, "Exception occurred while sending statistics to viewer", e);
        }
    }

    protected void writeMetadataToProto(SamplerData.Builder proto, SparkPlatform platform, CommandSender.Data creator, String comment, DataAggregator dataAggregator) {
        SamplerMetadata.Builder metadata = SamplerMetadata.newBuilder()
                .setSamplerEngine(getType().asProto())
                .setSamplerMode(getMode().asProto())
                .setStartTime(this.startTime)
                .setInterval(this.interval)
                .setThreadDumper(this.threadDumper.getMetadata())
                .setDataAggregator(dataAggregator.getMetadata());

        SparkMetadata.gather(platform, creator, getInitialGcStats()).writeTo(metadata);

        if (comment != null) {
            metadata.setComment(comment);
        }

        String libraryVersion = getLibraryVersion();
        if (libraryVersion != null) {
            metadata.setSamplerEngineVersion(libraryVersion);
        }

        int totalTicks = this.windowStatisticsCollector.getTotalTicks();
        if (totalTicks != -1) {
            metadata.setNumberOfTicks(totalTicks);
        }

        proto.setMetadata(metadata);
    }

    protected void writeDataToProto(SamplerData.Builder proto, DataAggregator dataAggregator, Function<ProtoTimeEncoder, NodeExporter> nodeExporterFunction, ClassSourceLookup classSourceLookup, Supplier<ClassFinder> classFinderSupplier) {
        List<ThreadNode> data = dataAggregator.exportData();
        data.sort(Comparator.comparing(ThreadNode::getThreadLabel));

        ClassSourceVisitor classSourceVisitor = ClassSourceVisitor.create(classSourceLookup, classFinderSupplier);

        ProtoTimeEncoder timeEncoder = new ProtoTimeEncoder(getMode().valueTransformer(), data);
        int[] timeWindows = timeEncoder.getKeys();
        for (int timeWindow : timeWindows) {
            proto.addTimeWindows(timeWindow);
        }

        this.windowStatisticsCollector.ensureHasStatisticsForAllWindows(timeWindows);
        proto.putAllTimeWindowStatistics(this.windowStatisticsCollector.export());

        NodeExporter exporter = nodeExporterFunction.apply(timeEncoder);

        for (ThreadNode entry : data) {
            proto.addThreads(exporter.export(entry));
            classSourceVisitor.visit(entry);
        }

        classSourceVisitor.exportToProto(proto);

        if (this.chunkLoads != null) {
            proto.setChunkLoads(this.chunkLoads.toProto());
        }
        if (this.slowTicks != null) {
            proto.setSlowTicks(this.slowTicks.toProto());
        }
    }
}
