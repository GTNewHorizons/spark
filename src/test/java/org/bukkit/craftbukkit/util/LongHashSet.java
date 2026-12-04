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

package org.bukkit.craftbukkit.util;

import java.util.HashSet;
import java.util.Set;

/** A stand-in for CraftBukkit's LongHashSet, Thermos's unload queue: the methods it and sparkNH use. */
public class LongHashSet {
    private final Set<Long> values = new HashSet<>();

    public boolean add(int msw, int lsw) {
        return add(toLong(msw, lsw));
    }

    public boolean add(long value) {
        return this.values.add(value);
    }

    public boolean contains(int msw, int lsw) {
        return this.values.contains(toLong(msw, lsw));
    }

    public long[] toArray() {
        return this.values.stream().mapToLong(Long::longValue).toArray();
    }

    public int size() {
        return this.values.size();
    }

    private static long toLong(int msw, int lsw) { // CraftBukkit's LongHash
        return ((long) msw << 32) + lsw - Integer.MIN_VALUE;
    }
}
