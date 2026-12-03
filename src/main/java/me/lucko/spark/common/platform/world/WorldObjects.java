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

import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * GTNH: how many tile entities, entities, chunks and worlds of each class the loaded worlds hold, for heap summaries.
 * A class with far more instances in memory than this is kept alive outside the worlds: a leak.
 */
public final class WorldObjects {
    private final Map<String, Integer> tileEntities = new TreeMap<>();
    private final Map<String, Integer> entities = new TreeMap<>();
    private final Map<String, Integer> chunks = new TreeMap<>();
    private final Map<String, Integer> worlds = new TreeMap<>();

    /** Lists a tile entity class with a count of 0 if the worlds hold none, so it can still be compared. */
    public void knownTileEntity(Class<?> type) {
        this.tileEntities.putIfAbsent(type.getName(), 0);
    }

    public void knownEntity(Class<?> type) {
        this.entities.putIfAbsent(type.getName(), 0);
    }

    public void knownChunk(Class<?> type) {
        this.chunks.putIfAbsent(type.getName(), 0);
    }

    public void knownWorld(Class<?> type) {
        this.worlds.putIfAbsent(type.getName(), 0);
    }

    public void addTileEntity(Class<?> type) {
        this.tileEntities.merge(type.getName(), 1, Integer::sum);
    }

    public void addEntity(Class<?> type) {
        this.entities.merge(type.getName(), 1, Integer::sum);
    }

    public void addChunk(Class<?> type) {
        this.chunks.merge(type.getName(), 1, Integer::sum);
    }

    public void addWorld(Class<?> type) {
        this.worlds.merge(type.getName(), 1, Integer::sum);
    }

    public SparkHeapProtos.WorldObjects toProto() {
        SparkHeapProtos.WorldObjects.Builder proto = SparkHeapProtos.WorldObjects.newBuilder();
        write(this.tileEntities, proto::addTileEntities);
        write(this.entities, proto::addEntities);
        write(this.chunks, proto::addChunks);
        write(this.worlds, proto::addWorlds);
        return proto.build();
    }

    private static void write(Map<String, Integer> counts, Consumer<ClassCount> add) {
        counts.forEach((name, count) -> add.accept(ClassCount.newBuilder().setClassName(name).setCount(count).build()));
    }

}
