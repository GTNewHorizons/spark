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

import java.util.HashMap;
import java.util.Map;

/**
 * GTNH: slow tick details on a server. Forge times each world's tick into {@code MinecraftServer.worldTickTimes}
 * (a ring of 100 per dimension, at {@code tickCounter % 100}), and Minecraft saves every world when
 * {@code tickCounter % 900 == 0}; both happen before the tick's end event.
 */
public final class Forge1710TickDetails implements TickDetails.Provider {
    private static final int SAVE_EVERY = 900;

    private final MinecraftServer server;
    private final ChunkLoadTracker chunkLoads;

    public Forge1710TickDetails(MinecraftServer server, ChunkLoadTracker chunkLoads) {
        this.server = server;
        this.chunkLoads = chunkLoads;
    }

    @Override
    public void onTickStart() {
        this.chunkLoads.startTick();
    }

    @Override
    public TickDetails capture() {
        int tick = this.server.getTickCounter();
        // without the nether allowed only the overworld ticks; the others keep times from earlier ticks
        boolean all = this.server.getAllowNether();
        Map<String, Long> worlds = new HashMap<>();
        for (Map.Entry<Integer, long[]> e : this.server.worldTickTimes.entrySet()) {
            int dimension = e.getKey();
            WorldServer world = DimensionManager.getWorld(dimension);
            if (world == null || (!all && dimension != 0)) {
                continue;
            }
            worlds.merge(worldName(world), e.getValue()[tick % 100], Long::sum);
        }
        return TickDetails.of(worlds, this.chunkLoads.tickLoads(), tick % SAVE_EVERY == 0 && saving());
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
