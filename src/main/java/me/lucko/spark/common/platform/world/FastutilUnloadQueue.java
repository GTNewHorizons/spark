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

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.Set;
import java.util.function.LongConsumer;

/**
 * GTNH: Hodgepodge's unload queue (a {@link LongOpenHashSet} it casts to {@code LongSet}), so a subclass of it.
 * Only loaded when the queue already is one, so fastutil is there.
 */
final class FastutilUnloadQueue extends LongOpenHashSet {
    private LongConsumer listener;

    private FastutilUnloadQueue(int expected) {
        super(expected);
    }

    static FastutilUnloadQueue copy(Set<Long> queue, LongConsumer listener) {
        FastutilUnloadQueue out = new FastutilUnloadQueue(Math.max(16, queue.size()));
        out.addAll((LongOpenHashSet) queue);
        out.listener = listener; // set last: the chunks already queued are not news
        return out;
    }

    @Override
    public boolean add(long key) {
        boolean added = super.add(key);
        LongConsumer listener = this.listener;
        if (added && listener != null) {
            listener.accept(key);
        }
        return added;
    }
}
