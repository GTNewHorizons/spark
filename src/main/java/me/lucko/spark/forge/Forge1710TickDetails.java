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

import me.lucko.spark.common.monitor.tick.TickDetails;
import me.lucko.spark.common.platform.world.ChunkLoadTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

/**
 * GTNH: slow tick details on a server. Forge times each world's tick into {@code MinecraftServer.worldTickTimes}
 * (a ring of 100 per dimension, at {@code tickCounter % 100}) before the tick's end event; a world that didn't tick
 * (on Forge, any but the overworld without the nether allowed) keeps the time of 100 ticks before, so only the times
 * written this tick count. Minecraft saves every world when {@code tickCounter % 900 == 0}, Bukkit hybrids (Thermos)
 * every {@code autosavePeriod} ticks (bukkit.yml's ticks-per.autosave, 6000 by default; 0: never).
 */
public final class Forge1710TickDetails implements TickDetails.Provider {
    private static final int SAVE_EVERY = 900;
    private static final Field AUTOSAVE_PERIOD = autosavePeriod();

    private final MinecraftServer server;
    private final ChunkLoadTracker chunkLoads;
    private final Map<Integer, Long> timesBefore = new HashMap<>(); // by dimension: this tick's slot as it started

    public Forge1710TickDetails(MinecraftServer server, ChunkLoadTracker chunkLoads) {
        this.server = server;
        this.chunkLoads = chunkLoads;
    }

    private static Field autosavePeriod() {
        try {
            Field field = MinecraftServer.class.getField("autosavePeriod");
            return field.getType() == int.class ? field : null;
        } catch (NoSuchFieldException | SecurityException e) {
            return null; // Forge
        }
    }

    @Override
    public void onTickStart() {
        this.chunkLoads.startTick();
        this.timesBefore.clear();
        int slot = (this.server.getTickCounter() + 1) % 100; // the counter goes up after the start event
        for (Map.Entry<Integer, long[]> e : this.server.worldTickTimes.entrySet()) {
            this.timesBefore.put(e.getKey(), e.getValue()[slot]);
        }
    }

    @Override
    public TickDetails capture() {
        int tick = this.server.getTickCounter();
        Map<Integer, Long> times = ticked(this.server.worldTickTimes, tick % 100, this.timesBefore);
        Map<Integer, String> names = new HashMap<>();
        for (WorldServer world : DimensionManager.getWorlds()) {
            names.put(world.provider.dimensionId, worldName(world));
        }
        Map<Integer, String> labels = labels(names);
        return TickDetails.of(byLabel(times, labels), byLabel(this.chunkLoads.tickLoads(), labels), saves(tick));
    }

    /** The time each world took this tick, by dimension: those whose time changed since it started. */
    static Map<Integer, Long> ticked(Map<Integer, long[]> worldTickTimes, int slot, Map<Integer, Long> before) {
        Map<Integer, Long> out = new HashMap<>();
        for (Map.Entry<Integer, long[]> e : worldTickTimes.entrySet()) {
            long nanos = e.getValue()[slot];
            Long was = before.get(e.getKey());
            if (nanos != 0 && (was == null || was != nanos)) {
                out.put(e.getKey(), nanos);
            }
        }
        return out;
    }

    /** Each world's name, or "name (DIM id)" for a name other worlds have too (Bukkit's worlds are all "Overworld"). */
    static Map<Integer, String> labels(Map<Integer, String> names) {
        Map<String, Integer> worlds = new HashMap<>();
        names.values().forEach(name -> worlds.merge(name, 1, Integer::sum));
        Map<Integer, String> out = new HashMap<>();
        names.forEach((dimension, name) -> out.put(dimension, worlds.get(name) > 1 ? name + " (DIM " + dimension + ")" : name));
        return out;
    }

    private static <V> Map<String, V> byLabel(Map<Integer, V> values, Map<Integer, String> labels) {
        Map<String, V> out = new HashMap<>();
        values.forEach((dimension, value) -> out.put(labels.getOrDefault(dimension, "DIM " + dimension), value));
        return out;
    }

    private boolean saves(int tick) {
        int every = SAVE_EVERY;
        if (AUTOSAVE_PERIOD != null) {
            try {
                every = AUTOSAVE_PERIOD.getInt(this.server);
            } catch (IllegalAccessException e) {
                // public: can't happen
            }
        }
        return every > 0 && tick % every == 0 && saving();
    }

    /** false after /save-off: the save tick then only saves the players. */
    private static boolean saving() {
        for (WorldServer world : DimensionManager.getWorlds()) {
            if (!world.levelSaving) {
                return true;
            }
        }
        return false;
    }

    /** The world's name, or "DIM id" for a mod's world that has none. */
    static String worldName(World world) {
        String name = world.provider.getDimensionName();
        return name != null ? name : "DIM " + world.provider.dimensionId;
    }
}
