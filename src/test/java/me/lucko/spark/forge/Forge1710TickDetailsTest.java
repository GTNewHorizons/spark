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

package me.lucko.spark.forge;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class Forge1710TickDetailsTest {

    @Test
    public void onlyWorldsThatTickedCount() { // the nether disallowed on Forge: only the overworld writes its time
        Map<Integer, long[]> times = new HashMap<>();
        times.put(0, new long[100]);
        times.put(1, new long[100]);
        times.put(7, new long[100]); // loaded during the tick, didn't tick
        times.get(0)[5] = 40;
        times.get(1)[5] = 30; // from 100 ticks before
        Map<Integer, Long> before = new HashMap<>();
        before.put(0, 10L);
        before.put(1, 30L);
        Map<Integer, Long> ticked = Forge1710TickDetails.ticked(times, 5, before);
        Map<Integer, Long> expected = new HashMap<>();
        expected.put(0, 40L);
        assertEquals(expected, ticked);
    }

    @Test
    public void worldsWithTheSameNameSayTheirDimension() { // Bukkit's extra worlds are all "Overworld"
        Map<Integer, String> names = new HashMap<>();
        names.put(0, "Overworld");
        names.put(42, "Overworld");
        names.put(-1, "Nether");
        Map<Integer, String> labels = Forge1710TickDetails.labels(names);
        assertEquals("Overworld (DIM 0)", labels.get(0));
        assertEquals("Overworld (DIM 42)", labels.get(42));
        assertEquals("Nether", labels.get(-1));
    }
}
