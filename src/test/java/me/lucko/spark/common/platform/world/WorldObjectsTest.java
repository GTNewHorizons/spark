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

import me.lucko.spark.proto.SparkHeapProtos;
import me.lucko.spark.proto.SparkHeapProtos.WorldObjects.ClassCount;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WorldObjectsTest {

    @Test
    public void countsByClassAndKeepsKnownClassesAtZero() {
        WorldObjects objects = new WorldObjects();
        objects.knownTileEntity(String.class); // registered, none loaded
        objects.knownTileEntity(Integer.class);
        objects.addTileEntity(Integer.class);
        objects.addTileEntity(Integer.class);
        objects.addTileEntity(Long.class); // loaded, not registered
        objects.knownEntity(Double.class);
        objects.knownChunk(Object.class);
        objects.addChunk(Object.class);
        objects.knownWorld(Thread.class);
        objects.addWorld(Thread.class);
        objects.addWorld(Thread.class);

        SparkHeapProtos.WorldObjects proto = objects.toProto();

        Map<String, Integer> tiles = counts(proto.getTileEntitiesList());
        assertEquals(3, tiles.size());
        assertEquals(0, tiles.get("java.lang.String"));
        assertEquals(2, tiles.get("java.lang.Integer"));
        assertEquals(1, tiles.get("java.lang.Long"));
        assertEquals(0, counts(proto.getEntitiesList()).get("java.lang.Double"));
        assertEquals(1, counts(proto.getChunksList()).get("java.lang.Object"));
        assertEquals(2, counts(proto.getWorldsList()).get("java.lang.Thread"));
    }

    @Test
    public void knownAfterCountedKeepsTheCount() {
        WorldObjects objects = new WorldObjects();
        objects.addEntity(Double.class);
        objects.knownEntity(Double.class);

        assertEquals(1, counts(objects.toProto().getEntitiesList()).get("java.lang.Double"));
        assertTrue(objects.toProto().getTileEntitiesList().isEmpty());
    }

    @Test
    public void skipsANullRegisteredClass() { // a mod registered a tile entity with a null class
        WorldObjects objects = new WorldObjects();
        objects.knownTileEntity(null);
        objects.knownEntity(null);
        objects.knownTileEntity(String.class);

        assertEquals(1, objects.toProto().getTileEntitiesCount());
        assertTrue(objects.toProto().getEntitiesList().isEmpty());
    }

    private static Map<String, Integer> counts(List<ClassCount> list) {
        Map<String, Integer> out = new HashMap<>();
        for (ClassCount c : list) {
            out.put(c.getClassName(), c.getCount());
        }
        return out;
    }
}
