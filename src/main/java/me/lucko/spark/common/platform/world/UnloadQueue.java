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

import java.util.AbstractSet;
import java.util.Iterator;
import java.util.Set;
import java.util.function.LongConsumer;

/**
 * GTNH: a chunk provider's queue of chunks to unload, with a listener told of each chunk newly queued. Minecraft has
 * no event for it, and {@code ChunkEvent.Unload} fires later, without what asked for the unload.
 */
public final class UnloadQueue {
    static final String FASTUTIL = "it.unimi.dsi.fastutil.longs.LongOpenHashSet"; // Hodgepodge's fast unload
    static final String VANILLA = "java.util.Collections$SetFromMap";

    private UnloadQueue() {
    }

    /**
     * The set to put in place of an unload queue, holding what it holds, or null for one already wrapped or of a kind
     * this doesn't know (a mod's own set: replacing it could break that mod).
     *
     * @param listener told the chunk key ({@code ChunkCoordIntPair.chunkXZ2Int}) of each chunk added
     */
    public static Set<Long> wrap(Set<Long> queue, LongConsumer listener) {
        String type = queue.getClass().getName();
        if (type.equals(FASTUTIL)) {
            return FastutilUnloadQueue.copy(queue, listener); // the class needs fastutil: loaded only here
        }
        if (type.equals(VANILLA)) {
            return new Wrapped(queue, listener);
        }
        return null;
    }

    /** Vanilla's concurrent set, kept as the backing set so it stays thread safe. */
    static final class Wrapped extends AbstractSet<Long> {
        private final Set<Long> queue;
        private final LongConsumer listener;

        Wrapped(Set<Long> queue, LongConsumer listener) {
            this.queue = queue;
            this.listener = listener;
        }

        @Override
        public boolean add(Long key) {
            boolean added = this.queue.add(key);
            if (added) {
                this.listener.accept(key);
            }
            return added;
        }

        @Override
        public boolean remove(Object key) {
            return this.queue.remove(key);
        }

        @Override
        public boolean contains(Object key) {
            return this.queue.contains(key);
        }

        @Override
        public Iterator<Long> iterator() {
            return this.queue.iterator();
        }

        @Override
        public int size() {
            return this.queue.size();
        }

        @Override
        public boolean isEmpty() {
            return this.queue.isEmpty();
        }

        @Override
        public void clear() {
            this.queue.clear();
        }
    }
}
