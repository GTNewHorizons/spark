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

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * GTNH: chunks forced loaded by chunk loading tickets, counted by the mod holding the ticket and world.
 */
public final class ForcedChunks {
    public static final int MAX_LISTED_CHUNKS = 1024; // coordinates across all entries, 2-6 bytes each

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Set<Object> tickets = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<String> chunks = new HashSet<>();

    /**
     * Adds one ticket forcing one chunk; a ticket forcing several chunks is added once per chunk.
     */
    public void add(String world, int dimension, int x, int z, Object ticket, String mod, boolean player, boolean entity) {
        String name = mod == null ? "(unknown)" : mod;
        Entry entry = this.entries.computeIfAbsent(name + '\0' + dimension, k -> new Entry(name, world, dimension));
        if (entry.tickets.add(ticket)) {
            entry.playerTickets += player ? 1 : 0;
            entry.entityTickets += entity ? 1 : 0;
        }
        entry.chunks.add(((long) z << 32) | (x & 0xFFFFFFFFL));
        this.tickets.add(ticket);
        this.chunks.add(dimension + ":" + x + ":" + z);
    }

    public ForcedChunkStatistics toProto() {
        List<Entry> sorted = new ArrayList<>(this.entries.values());
        // coordinates: the smallest entries are listed whole, the biggest share what is left of the limit
        sorted.sort(Comparator.comparingInt(e -> e.chunks.size()));
        Map<Entry, Integer> listed = new IdentityHashMap<>();
        int budget = MAX_LISTED_CHUNKS;
        for (int i = 0; i < sorted.size(); i++) {
            int take = Math.min(sorted.get(i).chunks.size(), budget / (sorted.size() - i));
            listed.put(sorted.get(i), take);
            budget -= take;
        }

        ForcedChunkStatistics.Builder proto = ForcedChunkStatistics.newBuilder()
                .setTickets(this.tickets.size())
                .setChunks(this.chunks.size());
        Collections.reverse(sorted);
        for (Entry entry : sorted) {
            ForcedChunkStatistics.Entry.Builder builder = ForcedChunkStatistics.Entry.newBuilder()
                    .setMod(entry.mod)
                    .setWorld(entry.world)
                    .setDimension(entry.dimension)
                    .setTickets(entry.tickets.size())
                    .setChunks(entry.chunks.size())
                    .setPlayerTickets(entry.playerTickets)
                    .setEntityTickets(entry.entityTickets);
            int left = listed.get(entry);
            for (long key : entry.chunks) {
                if (left-- <= 0) {
                    break;
                }
                builder.addXs((int) key).addZs((int) (key >> 32));
            }
            proto.addEntries(builder);
        }
        return proto.build();
    }

    private static final class Entry {
        final String mod;
        final String world;
        final int dimension;
        final Set<Object> tickets = Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<Long> chunks = new LinkedHashSet<>();
        int playerTickets;
        int entityTickets;

        Entry(String mod, String world, int dimension) {
            this.mod = mod;
            this.world = world;
            this.dimension = dimension;
        }
    }
}
