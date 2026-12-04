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

package me.lucko.spark.common.sampler.java;

import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.monitor.tick.SlowTickTrees;
import me.lucko.spark.common.sampler.AbstractSampler;
import me.lucko.spark.common.sampler.SamplerMode;
import me.lucko.spark.common.sampler.SamplerSettings;
import me.lucko.spark.common.sampler.SamplerType;
import me.lucko.spark.common.sampler.ThreadSample;
import me.lucko.spark.common.sampler.window.ProfilingWindowUtils;
import me.lucko.spark.common.sampler.window.WindowStatisticsCollector;
import me.lucko.spark.common.tick.TickHook;
import me.lucko.spark.common.util.MethodDisambiguator;
import me.lucko.spark.common.util.SparkScheduledThreadPoolExecutor;
import me.lucko.spark.common.util.SparkThreadFactory;
import me.lucko.spark.common.util.TimeUtil;
import me.lucko.spark.common.ws.SamplerViewerSocket;
import me.lucko.spark.proto.SparkSamplerProtos.SamplerData;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.Set;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

/**
 * A sampler implementation using Java (WarmRoast).
 */
public class JavaSampler extends AbstractSampler implements Runnable {

    /** GTNH: the pool can insert rounds out of order: the slow ticks' call trees are told once all up to one are in */
    private final SampleRounds rounds = new SampleRounds(this::slowTickSamplesUntil);

    /** Threads of {@link #workerPool}: a live export running on one of them must not wait for the pool */

    private final Set<Thread> workerThreads = ConcurrentHashMap.newKeySet();
    private final ScheduledExecutorService workerPool = createWorkerPool();

    // GTNH: samples already queued when the profiler stops must still be inserted before the final export.
    // Java 8 drops every queued task on shutdown under SparkScheduledThreadPoolExecutor's policy (Java 9+ keeps
    // zero-delay ones), and upstream's export no longer waits for them (4fe8349).
    private ScheduledExecutorService createWorkerPool() {
        ThreadFactory factory = new SparkThreadFactory("spark-java-sampler", false);
        SparkScheduledThreadPoolExecutor pool = new SparkScheduledThreadPoolExecutor(6, runnable -> {
            Thread thread = factory.newThread(runnable);
            this.workerThreads.add(thread);
            return thread;
        });
        pool.setExecuteExistingDelayedTasksAfterShutdownPolicy(true);
        return pool;
    }

    private void awaitQueuedSamples() {
        if (!this.workerPool.isShutdown() || this.workerThreads.contains(Thread.currentThread())) {
            return; // live export (window rotation): don't block the profiler or wait on our own pool
        }
        try {
            this.workerPool.awaitTermination(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The main sampling task */
    private ScheduledFuture<?> task;

    /** The task to send statistics to the viewer socket */
    private ScheduledFuture<?> socketStatisticsTask;

    /** The thread management interface for the current JVM */
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();

    /** Responsible for aggregating and then outputting collected sampling data */
    private final JavaDataAggregator dataAggregator;

    /** The last window that was profiled */
    private final AtomicInteger lastWindow = new AtomicInteger();
    
    public JavaSampler(SparkPlatform platform, SamplerSettings settings) {
        super(platform, settings);
        this.dataAggregator = new SimpleJavaDataAggregator(this.workerPool, settings.threadGrouper(), settings.interval(), settings.ignoreSleeping());
    }

    public JavaSampler(SparkPlatform platform, SamplerSettings settings, TickHook tickHook, int tickLengthThreshold) {
        super(platform, settings);
        this.dataAggregator = new TickedJavaDataAggregator(this.workerPool, settings.threadGrouper(), settings.interval(), settings.ignoreSleeping(), tickHook, tickLengthThreshold);
    }

    @Override
    public void start() {
        super.start();

        TickHook tickHook = this.platform.getTickHook();
        if (tickHook != null) {
            if (this.dataAggregator instanceof TickedJavaDataAggregator) {
                WindowStatisticsCollector.ExplicitTickCounter counter = this.windowStatisticsCollector.startCountingTicksExplicit(tickHook);
                ((TickedJavaDataAggregator) this.dataAggregator).setTickCounter(counter);
            } else {
                this.windowStatisticsCollector.startCountingTicks(tickHook);
            }
        }

        this.windowStatisticsCollector.recordWindowStartTime(ProfilingWindowUtils.monotonicTimeToWindow(this.startTime));
        this.task = this.workerPool.scheduleAtFixedRate(this, 0, this.interval, TimeUnit.MICROSECONDS);
        startSparkNHData(); // GTNH
    }

    @Override
    public void stop(boolean cancelled) {
        if (markStopped()) {
            stopNow(cancelled);
        }
    }

    private void stopNow(boolean cancelled) {
        super.stop(cancelled);

        this.task.cancel(false);

        if (this.socketStatisticsTask != null) {
            this.socketStatisticsTask.cancel(false);
        }

        if (!cancelled) {
            // collect statistics for the final window
            this.windowStatisticsCollector.measureNow(this.lastWindow.get());
        }

        this.workerPool.shutdown();
    }

    @Override
    public void run() {
        // this is effectively synchronized, the worker pool will not allow this task
        // to concurrently execute.
        try {
            long time = TimeUtil.monotonicCurrentTimeMillis();

            if (this.autoEndTime != -1 && this.autoEndTime <= time) {
                if (markStopped()) { // not if it was stopped by hand meanwhile: that one is uploaded already
                    stopNow(false);
                    this.future.complete(this);
                }
                return;
            }

            int window = ProfilingWindowUtils.monotonicTimeToWindow(time);
            long before = System.nanoTime();
            ThreadSample[] threadDumps = this.threadDumper.sampleThreads(this.threadBean);
            long nanos = before + (System.nanoTime() - before) / 2; // the dump waits for a safepoint: its middle
            this.workerPool.execute(new InsertDataTask(threadDumps, window, nanos, this.rounds.taken(nanos)));
        } catch (Throwable t) {
            stop(false);
            this.future.completeExceptionally(t);
        }
    }

    @Override
    public void attachSocket(SamplerViewerSocket socket) {
        super.attachSocket(socket);

        if (this.socketStatisticsTask == null) {
            this.socketStatisticsTask = this.workerPool.scheduleAtFixedRate(this::sendStatisticsToSocket, 10, 10, TimeUnit.SECONDS);
        }
    }

    private final class InsertDataTask implements Runnable {
        private final ThreadSample[] threadDumps;
        private final int window;
        private final long nanos; // when they were taken, for the slow ticks' call trees
        private final SampleRounds.Round round;

        InsertDataTask(ThreadSample[] threadDumps, int window, long nanos, SampleRounds.Round round) {
            this.threadDumps = threadDumps;
            this.window = window;
            this.nanos = nanos;
            this.round = round;
        }

        @Override
        public void run() {
            try {
                for (ThreadSample threadInfo : this.threadDumps) {
                    if (threadInfo == null || threadInfo.getThreadName() == null || threadInfo.getStackTrace() == null) {
                        continue;
                    }
                    JavaSampler.this.dataAggregator.insertData(threadInfo, this.window);
                    recordSlowTickSample(this.nanos, threadInfo.getThreadName(), threadInfo.getStackTrace(), SlowTickTrees.JAVA);
                }
            } finally {
                this.round.inserted();
            }

            // if we have just stepped over into a new window...
            int previousWindow = JavaSampler.this.lastWindow.getAndUpdate(previous -> Math.max(this.window, previous));
            if (previousWindow != 0 && previousWindow != this.window) {

                // record the start time for the new window
                JavaSampler.this.windowStatisticsCollector.recordWindowStartTime(this.window);

                // collect statistics for the previous window
                JavaSampler.this.windowStatisticsCollector.measureNow(previousWindow);

                // prune data older than the history size
                IntPredicate predicate = ProfilingWindowUtils.keepHistoryBefore(this.window);
                JavaSampler.this.dataAggregator.pruneData(predicate);
                JavaSampler.this.windowStatisticsCollector.pruneStatistics(predicate);
                JavaSampler.this.pruneSparkNHData(predicate, this.window); // GTNH

                JavaSampler.this.workerPool.execute(JavaSampler.this::processWindowRotate);
            }
        }
    }

    @Override
    protected boolean sendsSlowTickSamples() {
        return true;
    }

    @Override
    public SamplerData toProto(SparkPlatform platform, ExportProps exportProps) {
        awaitQueuedSamples();
        SamplerData.Builder proto = SamplerData.newBuilder();
        if (exportProps.channelInfo() != null) {
            proto.setChannelInfo(exportProps.channelInfo());
        }

        writeMetadataToProto(proto, platform, exportProps.creator(), exportProps.comment(), this.dataAggregator);

        MethodDisambiguator methodDisambiguator = new MethodDisambiguator(platform.createClassFinder());
        writeDataToProto(proto, this.dataAggregator, timeEncoder -> new JavaNodeExporter(timeEncoder, exportProps.mergeStrategy(), methodDisambiguator), exportProps.classSourceLookup().get(), platform::createClassFinder);

        return proto.build();
    }

    @Override
    public SamplerType getType() {
        return SamplerType.JAVA;
    }

    @Override
    public String getLibraryVersion() {
        return null;
    }

    @Override
    public SamplerMode getMode() {
        return SamplerMode.EXECUTION;
    }
}
