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

import me.lucko.spark.common.sampler.async.AsyncStackTraceElement;
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickStatistics;
import me.lucko.spark.proto.SparkSamplerProtos.SlowTickTree;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.IntPredicate;
import java.util.function.LongSupplier;

/**
 * GTNH: a call tree of the ticking thread for each of a profile's slowest ticks, from the samples the profiler takes
 * anyway: the profile's own trees are per minute, so they can't tell what one slow tick did.
 *
 * <p>Samples come with the {@link System#nanoTime()} they were taken at. The Java sampler sends them as it takes them:
 * those of a tick still running wait here until it ends, then go to its tree if it is kept, else are dropped.
 * async-profiler's come when its output is read, a minute later, and go straight to the tree of the tick they fell
 * in.</p>
 */
public final class SlowTickTrees {
    /** Ticks this long or longer get a tree... */
    public static final double THRESHOLD = 100; // ms
    /** ...the longest this many of them are sent, of the windows the profile kept. */
    public static final int MAX_TREES = 20;
    /**
     * Trees kept at most. A tree stays until MAX_TREES longer ticks came in its window or after, so a profile that
     * drops its oldest windows still has the longest ticks of the rest (long startup ticks don't crowd them out).
     */
    static final int MAX_KEPT = 60;
    /** Samples of a tick still running, at most: 10 s at the default 4 ms. Past it, the rest of the tick is left out. */
    static final int MAX_PENDING = 2500;
    /** The frame that stands for a call's callees left out at export. */
    public static final String SMALLER_CALLS = "(smaller calls)";
    /** At export, calls with less than this share of their tick's samples are left out (in their caller's time). */
    static final double MIN_SHARE = 0.01;
    /** At export, a tree keeps at most this many calls, the busiest (a call only with its caller). */
    static final int MAX_NODES = 1000;
    static final int MAX_DEPTH = 300;

    /** How to name the frames of a stack. */
    public interface Frames<T> {
        String className(T frame);

        String methodName(T frame);
    }

    public static final Frames<StackTraceElement> JAVA = new Frames<StackTraceElement>() {
        @Override
        public String className(StackTraceElement frame) {
            return frame.getClassName();
        }

        @Override
        public String methodName(StackTraceElement frame) {
            return frame.getMethodName();
        }
    };

    public static final Frames<AsyncStackTraceElement> ASYNC = new Frames<AsyncStackTraceElement>() {
        @Override
        public String className(AsyncStackTraceElement frame) {
            return frame.getClassName();
        }

        @Override
        public String methodName(AsyncStackTraceElement frame) {
            return frame.getMethodName();
        }
    };

    private final LongSupplier nanoTime;
    private volatile String thread; // the thread that ticks, named as samples name it
    private final TreeMap<Long, Tree> kept = new TreeMap<>(); // by the tick's start, ns
    private final List<Sample> pending = new ArrayList<>(); // samples of the tick running now (or none yet)
    private long lastEnd; // ns: samples before it belong to ticks that ended
    private boolean capped; // the tick running now had more than MAX_PENDING samples
    private final Queue<Tree> undrained = new ConcurrentLinkedQueue<>(); // trees with samples still to add

    public SlowTickTrees(LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.lastEnd = nanoTime.getAsLong();
    }

    /** On the thread that ticks, as a tick starts. */
    public void tickStarted() {
        String name = Thread.currentThread().getName();
        if (!name.equals(this.thread)) {
            this.thread = name;
        }
    }

    /**
     * On the thread that ticks, as each tick ends: keeps its tree if it is one of the longest, else drops its samples.
     *
     * @param duration ms
     * @param start ms since the profile started, as the slow tick list has it
     * @param window the profile window it ended in
     */
    public void tickEnded(double duration, long start, int window) {
        long end = this.nanoTime.getAsLong();
        long startNanos = end - (long) (duration * 1_000_000);
        Tree tree = null;
        synchronized (this) {
            if (duration >= THRESHOLD) {
                int longer = 0; // longer ticks in this window
                for (Iterator<Tree> it = this.kept.values().iterator(); it.hasNext(); ) {
                    Tree kept = it.next();
                    if (kept.duration > duration) {
                        longer += kept.window == window ? 1 : 0;
                    } else if (++kept.longerAfter >= MAX_TREES) {
                        it.remove(); // never among the longest MAX_TREES of the windows from its own on
                    }
                }
                if (longer < MAX_TREES) {
                    tree = new Tree(startNanos, end, start, (float) duration, window);
                    tree.longerAfter = longer;
                }
            }
            if (!this.pending.isEmpty()) {
                List<Sample> next = new ArrayList<>();
                long last = startNanos;
                for (Sample sample : this.pending) {
                    if (sample.nanos - end > 0) {
                        next.add(sample); // taken after the tick ended: the next tick's
                    } else if (tree != null && sample.nanos - startNanos >= 0) {
                        tree.waiting.add(sample);
                        last = sample.nanos - last > 0 ? sample.nanos : last;
                    }
                }
                if (tree != null && this.capped) {
                    tree.covered = (float) ((last - startNanos) / 1_000_000d);
                }
                this.pending.clear();
                this.pending.addAll(next);
            }
            this.capped = false;
            if (tree != null) {
                if (this.kept.size() >= MAX_KEPT) {
                    this.kept.values().remove(evictable());
                }
                this.kept.put(startNanos, tree); // samples find it from here on
            }
            this.lastEnd = end;
        }
        if (tree != null && !tree.waiting.isEmpty()) {
            this.undrained.add(tree); // built off the server thread, by the next sample or the export
        }
    }

    /** The tree closest to never being sent: the most longer ticks after it, then the shortest. */
    private Tree evictable() {
        Tree out = null;
        for (Tree tree : this.kept.values()) {
            if (out == null || tree.longerAfter > out.longerAfter
                    || tree.longerAfter == out.longerAfter && tree.duration < out.duration) {
                out = tree;
            }
        }
        return out;
    }

    /**
     * A sample of any thread; only the ticking thread's are kept.
     *
     * @param nanos when it was taken, {@link System#nanoTime()}
     */
    public <T> void add(long nanos, String threadName, T[] stack, Frames<T> frames) {
        add(nanos, threadName, stack, frames, 1);
    }

    /**
     * @param nanos when it was taken, {@link System#nanoTime()}
     * @param weight how many samples it stands for (async-profiler batches a thread's samples with the same stack)
     */
    public <T> void add(long nanos, String threadName, T[] stack, Frames<T> frames, int weight) {
        drain();
        if (stack.length == 0 || weight <= 0 || !threadName.equals(this.thread)) {
            return;
        }
        Sample sample = new Sample(nanos, stack, frames, weight);
        Tree tree;
        synchronized (this) {
            Map.Entry<Long, Tree> entry = this.kept.floorEntry(nanos);
            tree = entry != null && nanos - entry.getValue().end <= 0 ? entry.getValue() : null;
            if (tree == null) {
                if (nanos - this.lastEnd > 0) { // its tick hasn't ended yet
                    if (this.pending.size() < MAX_PENDING) {
                        this.pending.add(sample);
                    } else {
                        this.capped = true;
                    }
                }
                return;
            }
        }
        tree.log(sample);
    }

    private void drain() {
        Tree tree;
        while ((tree = this.undrained.poll()) != null) {
            tree.drain();
        }
    }

    /** Drops the trees of ticks in windows the profile dropped. */
    public synchronized void prune(IntPredicate windows) {
        this.kept.values().removeIf(tree -> windows.test(tree.window));
    }

    synchronized int treeCount() {
        return this.kept.size();
    }

    /** Adds the frame table and the MAX_TREES longest ticks' trees, in the order the ticks ran. */
    public void export(SlowTickStatistics.Builder proto) {
        drain();
        List<Tree> trees;
        synchronized (this) {
            trees = new ArrayList<>(this.kept.values());
        }
        if (trees.size() > MAX_TREES) {
            List<Tree> longest = new ArrayList<>(trees);
            longest.sort((a, b) -> Float.compare(b.duration, a.duration));
            Set<Tree> sent = Collections.newSetFromMap(new IdentityHashMap<>());
            sent.addAll(longest.subList(0, MAX_TREES));
            trees.removeIf(tree -> !sent.contains(tree));
        }
        Map<String, Integer> frameIndexes = new HashMap<>();
        for (Tree tree : trees) {
            SlowTickTree.Builder out = tree.export(frameIndexes, proto);
            if (out != null) {
                proto.addTrees(out);
            }
        }
    }

    private static final class Sample {
        final long nanos;
        final Object[] stack;
        final Frames<Object> frames;
        final int weight;

        @SuppressWarnings("unchecked")
        <T> Sample(long nanos, T[] stack, Frames<T> frames, int weight) {
            this.nanos = nanos;
            this.stack = stack;
            this.frames = (Frames<Object>) frames;
            this.weight = weight;
        }
    }

    private static final class Tree {
        final long startNanos;
        final long end;
        final long start; // ms since the profile started
        final float duration;
        final int window;
        int longerAfter; // ticks at least as long, in its window or later (guarded by the SlowTickTrees)
        float covered; // ms of the tick its samples cover, when it had more than MAX_PENDING; 0: all of it
        final List<Sample> waiting = new ArrayList<>(); // samples taken before the tick ended, added off the server thread
        final Node root = new Node(null, null);

        Tree(long startNanos, long end, long start, float duration, int window) {
            this.startNanos = startNanos;
            this.end = end;
            this.start = start;
            this.duration = duration;
            this.window = window;
        }

        synchronized void drain() {
            for (Sample sample : this.waiting) {
                insert(sample);
            }
            this.waiting.clear();
        }

        synchronized void log(Sample sample) {
            drain();
            insert(sample);
        }

        private void insert(Sample sample) {
            Node node = this.root;
            node.count += sample.weight;
            Object[] stack = sample.stack;
            for (int offset = 0; offset < Math.min(MAX_DEPTH, stack.length); offset++) {
                Object frame = stack[stack.length - 1 - offset];
                node = node.child(sample.frames.className(frame), sample.frames.methodName(frame));
                node.count += sample.weight;
            }
            node.self += sample.weight;
        }

        synchronized SlowTickTree.Builder export(Map<String, Integer> frameIndexes, SlowTickStatistics.Builder proto) {
            drain();
            if (this.root.count == 0) {
                return null;
            }
            SlowTickTree.Builder out = SlowTickTree.newBuilder()
                    .setStart(this.start)
                    .setDuration(this.duration)
                    .setSamples(this.root.count);
            if (this.covered > 0) {
                out.setCovered(this.covered);
            }
            Set<Node> kept = busiest(this.root);
            // pre-order, each node with how far back its parent is (index + 1 for the thread itself)
            Deque<Object[]> stack = new ArrayDeque<>(); // {node (null: SMALLER_CALLS), parent index, count}
            pushChildren(stack, this.root, -1, kept);
            int index = 0;
            while (!stack.isEmpty()) {
                Object[] entry = stack.pop();
                Node node = (Node) entry[0];
                int parent = (Integer) entry[1];
                String key = node == null ? SMALLER_CALLS : node.className + "." + node.methodName;
                Integer frame = frameIndexes.get(key);
                if (frame == null) {
                    frame = frameIndexes.size();
                    frameIndexes.put(key, frame);
                    proto.addFrames(key);
                }
                out.addFrames(frame).addParentOffsets(index - parent).addCounts((Integer) entry[2]);
                if (node != null) {
                    pushChildren(stack, node, index, kept);
                }
                index++;
            }
            return out;
        }

        /** The calls with MIN_SHARE of the samples or more, at most MAX_NODES of them, the busiest first. */
        private static Set<Node> busiest(Node root) {
            int min = Math.max(1, (int) Math.ceil(root.count * MIN_SHARE));
            Set<Node> kept = Collections.newSetFromMap(new IdentityHashMap<>());
            PriorityQueue<Node> next = new PriorityQueue<>((a, b) -> Integer.compare(b.count, a.count));
            next.add(root);
            while (!next.isEmpty() && kept.size() < MAX_NODES) {
                Node node = next.poll();
                if (node != root) {
                    kept.add(node);
                }
                if (node.children != null) {
                    for (Node child : node.children) {
                        if (child.count >= min) {
                            next.add(child);
                        }
                    }
                }
            }
            return kept;
        }

        /** A node's kept callees, then one SMALLER_CALLS for the rest of their time, so it isn't the node's own. */
        private static void pushChildren(Deque<Object[]> stack, Node node, int index, Set<Node> kept) {
            if (node.children == null) {
                return;
            }
            int left = node.count - node.self;
            for (Node child : node.children) {
                left -= kept.contains(child) ? child.count : 0;
            }
            if (left > 0) {
                stack.push(new Object[]{null, index, left});
            }
            for (int i = node.children.size() - 1; i >= 0; i--) { // popped in their own order
                Node child = node.children.get(i);
                if (kept.contains(child)) {
                    stack.push(new Object[]{child, index, child.count});
                }
            }
        }
    }

    private static final class Node {
        final String className;
        final String methodName;
        int count;
        int self; // samples whose stack ends here
        List<Node> children;

        Node(String className, String methodName) {
            this.className = className;
            this.methodName = methodName;
        }

        Node child(String className, String methodName) {
            if (this.children == null) {
                this.children = new ArrayList<>(2);
            }
            for (Node child : this.children) {
                if (child.methodName.equals(methodName) && child.className.equals(className)) {
                    return child;
                }
            }
            Node child = new Node(className, methodName);
            this.children.add(child);
            return child;
        }
    }
}
