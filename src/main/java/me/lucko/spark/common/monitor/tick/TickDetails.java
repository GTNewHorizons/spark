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

package me.lucko.spark.common.monitor.tick;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * GTNH: what one slow tick did, measured exactly rather than sampled: the time each world took, the chunks it
 * loaded, and whether Minecraft's world save ran in it.
 */
public final class TickDetails {
    /** Worlds listed by name per tick, the slowest first; the rest are summed. */
    public static final int MAX_WORLDS = 3;

    final String[] worlds;
    final float[] worldTimes; // ms
    final float otherWorldTime; // ms in the worlds not listed
    final int chunkLoads;
    final String chunkLoadWorld; // the world that loaded the most chunks, or null
    final boolean save;

    TickDetails(String[] worlds, float[] worldTimes, float otherWorldTime, int chunkLoads, String chunkLoadWorld, boolean save) {
        this.worlds = worlds;
        this.worldTimes = worldTimes;
        this.otherWorldTime = otherWorldTime;
        this.chunkLoads = chunkLoads;
        this.chunkLoadWorld = chunkLoadWorld;
        this.save = save;
    }

    /**
     * @param worldNanos time each world took this tick, in ns
     * @param chunkLoads chunks loaded this tick, by world
     * @param save whether the world save ran this tick
     */
    public static TickDetails of(Map<String, Long> worldNanos, Map<String, Integer> chunkLoads, boolean save) {
        List<Map.Entry<String, Long>> slowest = new ArrayList<>(worldNanos.entrySet());
        slowest.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        int listed = Math.min(MAX_WORLDS, slowest.size());
        String[] worlds = new String[listed];
        float[] times = new float[listed];
        long other = 0;
        for (int i = 0; i < slowest.size(); i++) {
            long nanos = Math.max(0, slowest.get(i).getValue());
            if (i < listed) {
                worlds[i] = slowest.get(i).getKey();
                times[i] = nanos / 1e6f;
            } else {
                other += nanos;
            }
        }

        int loads = 0;
        String most = null;
        int mostLoads = 0;
        for (Map.Entry<String, Integer> e : chunkLoads.entrySet()) {
            loads += e.getValue();
            if (e.getValue() > mostLoads) {
                mostLoads = e.getValue();
                most = e.getKey();
            }
        }
        return new TickDetails(worlds, times, other / 1e6f, loads, most, save);
    }

    /**
     * Supplies the details of slow ticks; platforms that can't measure them have none.
     */
    public interface Provider {
        /** As each tick starts, on the thread that ticks. */
        void onTickStart();

        /** As a slow tick ends, on the thread that ticks. Called again for the same tick by each profile running. */
        TickDetails capture();

        /** The profile ended. */
        default void close() {
        }
    }

}
