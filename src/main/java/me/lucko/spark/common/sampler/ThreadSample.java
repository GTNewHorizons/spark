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

import java.lang.management.ThreadInfo;

/**
 * One sampled thread: what the Java sampler needs from a {@link ThreadInfo}, which can't be created directly when
 * the stack comes from {@link Thread#getStackTrace()} instead of the ThreadMXBean.
 */
public final class ThreadSample {
    private final long threadId;
    private final String threadName;
    private final Thread.State threadState;
    private final StackTraceElement[] stackTrace;

    public ThreadSample(long threadId, String threadName, Thread.State threadState, StackTraceElement[] stackTrace) {
        this.threadId = threadId;
        this.threadName = threadName;
        this.threadState = threadState;
        this.stackTrace = stackTrace;
    }

    /** @return the sample, or null for a thread that had ended (the ThreadMXBean returns null for those) */
    public static ThreadSample of(ThreadInfo info) {
        if (info == null) {
            return null;
        }
        return new ThreadSample(info.getThreadId(), info.getThreadName(), info.getThreadState(), info.getStackTrace());
    }

    public long getThreadId() {
        return this.threadId;
    }

    public String getThreadName() {
        return this.threadName;
    }

    public Thread.State getThreadState() {
        return this.threadState;
    }

    public StackTraceElement[] getStackTrace() {
        return this.stackTrace;
    }
}
