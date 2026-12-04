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

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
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
 * GTNH: slow tick details on a server. Forge times each world's turn of the tick into
 * {@code MinecraftServer.worldTickTimes} (a ring of 100 per dimension, at {@code tickCounter % 100}) before the tick's
 * end event, also for a world it skips (on Forge, any but the overworld without the nether allowed), and drops the ring
 * of a world it unloads at the end of the tick. So the worlds that ticked are those that fired a world tick event,
 * with the ring they had then. Minecraft saves every world when {@code tickCounter % 900 == 0}, Bukkit hybrids
 * (Thermos) every {@code autosavePeriod} ticks (bukkit.yml's ticks-per.autosave, 6000 by default; 0: never).
 */
public final class Forge1710TickDetails implements TickDetails.Provider {
    private static final int SAVE_EVERY = 900;
    private static final Field AUTOSAVE_PERIOD = autosavePeriod();

    private final MinecraftServer server;
    private final ChunkLoadTracker chunkLoads;
    private final WorldTicks worldTicks = new WorldTicks(this);
    private final Map<Integer, long[]> tickedTimes = new HashMap<>(); // by dimension: the worlds that ticked this tick
    private final Map<Integer, String> tickedNames = new HashMap<>();

    public Forge1710TickDetails(MinecraftServer server, ChunkLoadTracker chunkLoads) {
        this.server = server;
        this.chunkLoads = chunkLoads;
        FMLCommonHandler.instance().bus().register(this.worldTicks);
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
        this.tickedTimes.clear();
        this.tickedNames.clear();
    }

    @Override
    public TickDetails capture() {
        int tick = this.server.getTickCounter();
        Map<Integer, String> names = new HashMap<>(this.tickedNames);
        for (WorldServer world : DimensionManager.getWorlds()) {
            names.put(world.provider.dimensionId, worldName(world));
        }
        Map<Integer, String> labels = labels(names);
        Map<Integer, Long> times = times(this.tickedTimes, tick % 100);
        return TickDetails.of(byLabel(times, labels), byLabel(this.chunkLoads.tickLoads(), labels), saves(tick));
    }

    @Override
    public void close() {
        FMLCommonHandler.instance().bus().unregister(this.worldTicks);
    }

    /** Each ticked world's time this tick, by dimension, from its ring. */
    static Map<Integer, Long> times(Map<Integer, long[]> rings, int slot) {
        Map<Integer, Long> out = new HashMap<>();
        rings.forEach((dimension, ring) -> out.put(dimension, ring[slot]));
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

    // public: FML's generated event handlers call it directly
    public static final class WorldTicks {
        private final Forge1710TickDetails details;

        WorldTicks(Forge1710TickDetails details) {
            this.details = details;
        }

        @SubscribeEvent
        public void onWorldTick(TickEvent.WorldTickEvent e) {
            if (e.phase == TickEvent.Phase.END && e.side == Side.SERVER) {
                int dimension = e.world.provider.dimensionId;
                long[] ring = this.details.server.worldTickTimes.get(dimension); // gone by the tick's end if unloaded
                if (ring != null) {
                    this.details.tickedTimes.put(dimension, ring);
                    this.details.tickedNames.put(dimension, worldName(e.world));
                }
            }
        }
    }

}
