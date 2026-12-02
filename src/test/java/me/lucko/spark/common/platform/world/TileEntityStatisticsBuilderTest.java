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

import me.lucko.spark.proto.SparkProtos.TileEntityStatistics;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TileEntityStatisticsBuilderTest {

    @Test
    public void nothingWhenThePlatformDoesNotCount() {
        Map<String, List<Chunk>> worlds = Collections.singletonMap("Overworld", Collections.singletonList(new Chunk(0, 0, null)));
        assertNull(TileEntityStatisticsBuilder.build(worlds));
    }

    @Test
    public void countsTypesWorldsAndChunks() {
        Map<String, List<Chunk>> worlds = new LinkedHashMap<>();
        worlds.put("Overworld", list(
                chunk(1, 2, "gregtech:pipe", 5, 5, "net.minecraft.tileentity.TileEntityChest", 2, 0),
                chunk(3, 4)));
        worlds.put("Nether", list(chunk(-1, -1, "gregtech:pipe", 1, 1)));

        TileEntityStatistics stats = TileEntityStatisticsBuilder.build(worlds);

        assertEquals(8, stats.getTotal());
        assertEquals(6, stats.getTicking());
        assertEquals(list("gregtech:pipe", "net.minecraft.tileentity.TileEntityChest"), stats.getTypesList());
        assertEquals(list(6, 2), stats.getTypeTotalsList());
        assertEquals(list(6, 0), stats.getTypeTickingList());

        TileEntityStatistics.World overworld = stats.getWorlds(0);
        assertEquals("Overworld", overworld.getName());
        assertEquals(7, overworld.getTotal());
        assertEquals(1, overworld.getChunks()); // the empty chunk isn't counted

        assertEquals(2, stats.getChunksCount());
        TileEntityStatistics.Chunk first = stats.getChunks(0);
        assertEquals(0, first.getWorld());
        assertEquals(1, first.getX());
        assertEquals(2, first.getZ());
        assertEquals(7, first.getTotal());
        assertEquals(list(0, 1), first.getTypesList());
        assertEquals(list(5, 2), first.getTypeTotalsList());
        assertEquals(list(5, 0), first.getTypeTickingList());
        assertEquals(1, stats.getChunks(1).getWorld());
    }

    @Test
    public void picksTheMostTickingChunksThenTheFullestOnes() {
        List<Chunk> chunks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            chunks.add(chunk(i, 0, "ticking", i + 1, i + 1)); // chunk i: i+1 ticking
            chunks.add(chunk(i, 1, "cable", 1000 + i, 0)); // full of non-ticking ones
        }
        TileEntityStatistics stats = TileEntityStatisticsBuilder.build(Collections.singletonMap("w", chunks));

        int byTicking = TileEntityStatisticsBuilder.MAX_CHUNKS - TileEntityStatisticsBuilder.CHUNKS_BY_TOTAL;
        assertEquals(TileEntityStatisticsBuilder.MAX_CHUNKS, stats.getChunksCount());
        for (int i = 0; i < byTicking; i++) {
            assertEquals(100 - i, stats.getChunks(i).getTicking());
        }
        for (int i = byTicking; i < stats.getChunksCount(); i++) {
            assertEquals(1099 - (i - byTicking), stats.getChunks(i).getTotal());
        }
    }

    @Test
    public void staysSmallOnAHugeServer() {
        // 20 worlds of 1000 chunks, each with 30 types out of 5000 long names: the worst case for the type list
        Random random = new Random(1);
        Map<String, List<Chunk>> worlds = new HashMap<>();
        for (int w = 0; w < 20; w++) {
            List<Chunk> chunks = new ArrayList<>();
            for (int c = 0; c < 1000; c++) {
                TileEntityCounts counts = new TileEntityCounts();
                for (int t = 0; t < 30; t++) {
                    String type = "com.example.somemod.common.tileentity.machines.advanced.TileEntityMachine" + random.nextInt(5000);
                    for (int n = random.nextInt(200); n >= 0; n--) {
                        counts.add(type, random.nextBoolean());
                    }
                }
                chunks.add(new Chunk(c, w, counts));
            }
            worlds.put("World " + w, chunks);
        }

        TileEntityStatistics stats = TileEntityStatisticsBuilder.build(worlds);

        int maxTypes = Math.max(TileEntityStatisticsBuilder.MAX_TYPES,
                TileEntityStatisticsBuilder.MAX_CHUNKS * TileEntityStatisticsBuilder.MAX_CHUNK_TYPES);
        assertTrue(stats.getTypesCount() <= maxTypes, stats.getTypesCount() + " types");
        assertEquals(TileEntityStatisticsBuilder.MAX_CHUNKS, stats.getChunksCount());
        stats.getChunksList().forEach(c -> assertEquals(TileEntityStatisticsBuilder.MAX_CHUNK_TYPES, c.getTypesCount()));
        int size = stats.getSerializedSize();
        assertTrue(size < 32 * 1024, size + " bytes");
    }

    private static Chunk chunk(int x, int z, Object... typeTotalTicking) {
        TileEntityCounts counts = new TileEntityCounts();
        for (int i = 0; i < typeTotalTicking.length; i += 3) {
            int total = (Integer) typeTotalTicking[i + 1];
            int ticking = (Integer) typeTotalTicking[i + 2];
            for (int n = 0; n < total; n++) {
                counts.add((String) typeTotalTicking[i], n < ticking);
            }
        }
        return new Chunk(x, z, counts);
    }

    @SafeVarargs
    private static <T> List<T> list(T... items) {
        List<T> out = new ArrayList<>();
        Collections.addAll(out, items);
        return out;
    }

    private static final class Chunk extends AbstractChunkInfo<String> {
        private final TileEntityCounts tileEntities;

        Chunk(int x, int z, TileEntityCounts tileEntities) {
            super(x, z);
            this.tileEntities = tileEntities;
        }

        @Override
        public CountMap<String> getEntityCounts() {
            return new CountMap.Simple<>(new HashMap<>());
        }

        @Override
        public String entityTypeName(String type) {
            return type;
        }

        @Override
        public TileEntityCounts getTileEntityCounts() {
            return this.tileEntities;
        }
    }
}
