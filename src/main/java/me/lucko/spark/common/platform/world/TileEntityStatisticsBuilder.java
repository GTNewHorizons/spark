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

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * GTNH: builds {@link TileEntityStatistics} from the chunks' {@link TileEntityCounts}, bounded so that a server with
 * thousands of loaded chunks adds a few KB: the chunks with the most ticking tile entities (and a few with the most
 * tile entities), their biggest types, and the types with the most ticking tile entities overall.
 */
public final class TileEntityStatisticsBuilder {
    static final int MAX_CHUNKS = 32;
    /** Of MAX_CHUNKS, picked by all their tile entities: chunks full of non-ticking ones (slow to save and load). */
    static final int CHUNKS_BY_TOTAL = 8;
    static final int MAX_CHUNK_TYPES = 10;
    /** The chunks' types count towards it, but are always listed. */
    static final int MAX_TYPES = 160;

    /** Orders {total, ticking} counts: most ticking first, then most in all. */
    private static final Comparator<int[]> MOST_TICKING =
            Comparator.<int[]>comparingInt(c -> c[1]).thenComparingInt(c -> c[0]).reversed();

    private TileEntityStatisticsBuilder() {
    }

    /** Null when no chunk reports tile entity counts (the platform doesn't count them). */
    public static TileEntityStatistics build(Map<String, ? extends List<? extends ChunkInfo<?>>> worlds) {
        TileEntityStatistics.Builder out = TileEntityStatistics.newBuilder();
        Map<String, int[]> types = new HashMap<>(); // type -> {total, ticking}, all worlds
        List<Candidate> candidates = new ArrayList<>();
        boolean reported = false;
        int total = 0;
        int ticking = 0;

        for (Map.Entry<String, ? extends List<? extends ChunkInfo<?>>> world : worlds.entrySet()) {
            int worldIndex = out.getWorldsCount();
            int worldTotal = 0;
            int worldTicking = 0;
            int worldChunks = 0;
            for (ChunkInfo<?> chunk : world.getValue()) {
                TileEntityCounts counts = chunk.getTileEntityCounts();
                if (counts == null) {
                    continue;
                }
                reported = true;
                if (counts.total() == 0) {
                    continue;
                }
                worldTotal += counts.total();
                worldTicking += counts.ticking();
                worldChunks++;
                counts.forEach((type, c) -> {
                    int[] sum = types.computeIfAbsent(type, t -> new int[2]);
                    sum[0] += c[0];
                    sum[1] += c[1];
                });
                candidates.add(new Candidate(worldIndex, chunk, counts));
            }
            out.addWorlds(TileEntityStatistics.World.newBuilder()
                    .setName(world.getKey())
                    .setTotal(worldTotal)
                    .setTicking(worldTicking)
                    .setChunks(worldChunks));
            total += worldTotal;
            ticking += worldTicking;
        }
        if (!reported) {
            return null;
        }

        List<Candidate> chunks = pickChunks(candidates);
        Set<String> listed = new LinkedHashSet<>();
        List<List<Map.Entry<String, int[]>>> chunkTypes = new ArrayList<>();
        for (Candidate chunk : chunks) {
            List<Map.Entry<String, int[]>> biggest = new ArrayList<>();
            chunk.counts.forEach((type, c) -> biggest.add(new AbstractMap.SimpleImmutableEntry<>(type, c)));
            biggest.sort(Map.Entry.comparingByValue(MOST_TICKING));
            List<Map.Entry<String, int[]>> kept = biggest.subList(0, Math.min(MAX_CHUNK_TYPES, biggest.size()));
            kept.forEach(e -> listed.add(e.getKey()));
            chunkTypes.add(kept);
        }

        List<Map.Entry<String, int[]>> byTicking = new ArrayList<>(types.entrySet());
        byTicking.sort(Map.Entry.comparingByValue(MOST_TICKING));
        for (Map.Entry<String, int[]> type : byTicking) {
            if (listed.size() >= MAX_TYPES) {
                break;
            }
            listed.add(type.getKey());
        }
        List<String> order = new ArrayList<>(listed);
        order.sort(Comparator.comparing(types::get, MOST_TICKING));

        Map<String, Integer> index = new HashMap<>();
        for (String type : order) {
            int[] c = types.get(type);
            index.put(type, index.size());
            out.addTypes(type).addTypeTotals(c[0]).addTypeTicking(c[1]);
        }

        for (int i = 0; i < chunks.size(); i++) {
            Candidate chunk = chunks.get(i);
            TileEntityStatistics.Chunk.Builder proto = TileEntityStatistics.Chunk.newBuilder()
                    .setWorld(chunk.world)
                    .setX(chunk.chunk.getX())
                    .setZ(chunk.chunk.getZ())
                    .setTotal(chunk.counts.total())
                    .setTicking(chunk.counts.ticking());
            for (Map.Entry<String, int[]> type : chunkTypes.get(i)) {
                proto.addTypes(index.get(type.getKey()))
                        .addTypeTotals(type.getValue()[0])
                        .addTypeTicking(type.getValue()[1]);
            }
            out.addChunks(proto);
        }

        return out.setTotal(total).setTicking(ticking).build();
    }

    private static List<Candidate> pickChunks(List<Candidate> candidates) {
        List<Candidate> rest = new ArrayList<>(candidates);
        rest.sort(Comparator.comparing(c -> c.sortKey, MOST_TICKING));
        List<Candidate> picked = new ArrayList<>();
        int byTicking = Math.min(MAX_CHUNKS - CHUNKS_BY_TOTAL, rest.size());
        for (int i = 0; i < byTicking && rest.get(i).counts.ticking() > 0; i++) {
            picked.add(rest.get(i));
        }
        rest.subList(0, picked.size()).clear();
        rest.sort(Comparator.comparingInt((Candidate c) -> c.counts.total()).reversed());
        for (int i = 0; picked.size() < MAX_CHUNKS && i < rest.size(); i++) {
            picked.add(rest.get(i));
        }
        return picked;
    }

    private static final class Candidate {
        final int world;
        final ChunkInfo<?> chunk;
        final TileEntityCounts counts;
        final int[] sortKey;

        Candidate(int world, ChunkInfo<?> chunk, TileEntityCounts counts) {
            this.world = world;
            this.chunk = chunk;
            this.counts = counts;
            this.sortKey = new int[]{counts.total(), counts.ticking()};
        }
    }
}
