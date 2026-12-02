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

import me.lucko.spark.proto.SparkProtos.ForcedChunkStatistics;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ForcedChunksTest {

    @Test
    public void countsTicketsAndChunksByModAndWorld() {
        ForcedChunks forced = new ForcedChunks();
        Object loader = new Object();
        Object cart = new Object();
        Object personal = new Object();
        for (int x = 0; x < 3; x++) {
            for (int z = -1; z < 2; z++) {
                forced.add("Overworld", 0, x, z, loader, "gregtech", false, false); // a 3x3 chunk loader
            }
        }
        forced.add("Overworld", 0, 0, 0, cart, "Railcraft", false, true); // a chunk the loader forces too
        forced.add("Nether", -1, -5, 7, personal, "ChickenChunks", true, false);
        forced.add("Nether", -1, -5, 7, loader, "gregtech", false, false);

        ForcedChunkStatistics stats = forced.toProto();

        assertEquals(3, stats.getTickets());
        assertEquals(10, stats.getChunks());
        ForcedChunkStatistics.Entry gt = stats.getEntries(0);
        assertEquals("gregtech", gt.getMod());
        assertEquals("Overworld", gt.getWorld());
        assertEquals(1, gt.getTickets());
        assertEquals(9, gt.getChunks());
        assertEquals(9, gt.getXsCount());
        assertEquals(Arrays.asList(0, 0, 0), gt.getXsList().subList(0, 3));
        assertEquals(Arrays.asList(-1, 0, 1), gt.getZsList().subList(0, 3));
        ForcedChunkStatistics.Entry chicken = stats.getEntriesList().stream()
                .filter(e -> e.getMod().equals("ChickenChunks")).findFirst().orElseThrow(AssertionError::new);
        assertEquals(-1, chicken.getDimension());
        assertEquals(1, chicken.getPlayerTickets());
        assertEquals(Arrays.asList(-5), chicken.getXsList());
        assertEquals(Arrays.asList(7), chicken.getZsList());
        assertEquals(1, stats.getEntriesList().stream().filter(e -> e.getMod().equals("Railcraft")).findFirst().get().getEntityTickets());
        assertEquals(4, stats.getEntriesCount()); // gregtech in two worlds
    }

    @Test
    public void smallEntriesAreListedWholeAndBigOnesShareTheRest() {
        ForcedChunks forced = new ForcedChunks();
        for (int i = 0; i < 5000; i++) {
            forced.add("Overworld", 0, i, 0, "big", "big", false, false);
        }
        for (int i = 0; i < 3000; i++) {
            forced.add("Overworld", 0, i, 1, "bigger", "bigger", false, false);
        }
        for (int i = 0; i < 10; i++) {
            forced.add("Overworld", 0, i, 2, "small", "small", false, false);
        }
        ForcedChunkStatistics stats = forced.toProto();
        assertEquals("big", stats.getEntries(0).getMod());
        assertEquals(10, stats.getEntries(2).getXsCount());
        int listed = stats.getEntriesList().stream().mapToInt(ForcedChunkStatistics.Entry::getXsCount).sum();
        assertEquals(ForcedChunks.MAX_LISTED_CHUNKS, listed);
        assertEquals(507, stats.getEntries(0).getXsCount());
    }

    @Test
    public void staysSmall() { // 100 mods and worlds, far from spawn
        ForcedChunks forced = new ForcedChunks();
        for (int e = 0; e < 100; e++) {
            for (int i = 0; i < 200; i++) {
                forced.add("Dimension number " + e, e, 100_000 + i, -100_000 - e, e, "somemodid" + e, i % 2 == 0, false);
            }
        }
        int size = forced.toProto().getSerializedSize();
        assertTrue(size < 16 * 1024, size + " bytes");
    }
}
