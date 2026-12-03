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
import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class UnloadQueueTest {

    private final List<Long> queued = new ArrayList<>();

    @Test
    public void wrapsVanillasQueue() { // ChunkProviderServer: Collections.newSetFromMap(new ConcurrentHashMap())
        Set<Long> vanilla = Collections.newSetFromMap(new ConcurrentHashMap<>());
        vanilla.add(1L);
        Set<Long> queue = UnloadQueue.wrap(vanilla, this.queued::add);

        assertTrue(queue.contains(1L));
        assertTrue(queue.add(2L));
        assertFalse(queue.add(2L));
        assertFalse(queue.add(1L));
        assertEquals(Arrays.asList(2L), this.queued);
        Long next = queue.iterator().next();
        assertTrue(queue.remove(next));
        assertEquals(1, vanilla.size());
        assertNull(UnloadQueue.wrap(queue, this.queued::add)); // wrapped once only
    }

    @Test
    public void wrapsHodgepodgesQueueAsALongSet() { // Hodgepodge casts the queue to LongSet
        LongOpenHashSet hodgepodge = new LongOpenHashSet();
        hodgepodge.add(-5L << 32 | 7);
        Set<Long> queue = UnloadQueue.wrap(hodgepodge, this.queued::add);

        LongSet longs = (LongSet) queue;
        assertTrue(longs.contains(-5L << 32 | 7));
        assertTrue(queue.add(3L)); // vanilla's add(Long)
        assertTrue(longs.add(4L));
        assertFalse(longs.add(4L));
        assertEquals(Arrays.asList(3L, 4L), this.queued);
        longs.iterator().nextLong();
        assertEquals(3, longs.size());
        assertNull(UnloadQueue.wrap(queue, this.queued::add));
    }

    @Test
    public void leavesOtherQueuesAlone() {
        assertNull(UnloadQueue.wrap(new HashSet<>(), this.queued::add));
    }
}
