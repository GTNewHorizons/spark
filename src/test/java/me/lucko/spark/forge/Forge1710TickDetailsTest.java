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
    public void readsEachTickedWorldsSlot() {
        Map<Integer, long[]> rings = new HashMap<>();
        rings.put(0, new long[100]);
        rings.put(-1, new long[100]);
        rings.get(0)[5] = 40;
        rings.get(-1)[5] = 30;
        rings.get(-1)[4] = 99; // the tick before
        Map<Integer, Long> expected = new HashMap<>();
        expected.put(0, 40L);
        expected.put(-1, 30L);
        assertEquals(expected, Forge1710TickDetails.times(rings, 5));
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
