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

import org.bukkit.craftbukkit.util.LongHashSet;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BukkitUnloadQueueTest {
    private final List<Long> queued = new ArrayList<>();

    @Test
    public void wrapsThermossQueue() throws ReflectiveOperationException {
        LongHashSet thermos = new LongHashSet();
        thermos.add(3, 4);
        LongHashSet queue = (LongHashSet) BukkitUnloadQueue.wrap(thermos, this.queued::add);

        assertTrue(queue.contains(3, 4)); // what was queued stays queued
        assertTrue(queue.add(-5, 7)); // how ChunkProviderServer queues a chunk
        assertFalse(queue.add(-5, 7));
        assertFalse(queue.add(3, 4));
        assertEquals(2, queue.size());
        assertEquals(Arrays.asList(-5L & 0xFFFFFFFFL | 7L << 32), this.queued); // as chunkXZ2Int: x low, z high
        assertEquals(-5, (int) (long) this.queued.get(0));
        assertEquals(7, (int) (this.queued.get(0) >> 32));

        assertNull(BukkitUnloadQueue.wrap(queue, this.queued::add)); // wrapped once only
        LongHashSet other = (LongHashSet) BukkitUnloadQueue.wrap(new LongHashSet(), this.queued::add);
        assertSame(queue.getClass(), other.getClass()); // made once
    }

    @Test
    public void leavesOtherQueuesAlone() throws ReflectiveOperationException {
        assertNull(BukkitUnloadQueue.wrap(new Object(), this.queued::add));
    }
}
