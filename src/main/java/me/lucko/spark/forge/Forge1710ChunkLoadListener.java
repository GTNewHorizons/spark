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

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import me.lucko.spark.common.platform.world.ChunkLoadTracker;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.world.ChunkEvent;

import java.util.function.Supplier;

/**
 * GTNH: reports the server's chunk loads and unloads to a {@link ChunkLoadTracker}. Register on MinecraftForge.EVENT_BUS.
 */
public final class Forge1710ChunkLoadListener {
    private static final Supplier<String> CAUSE = () -> ChunkLoadTracker.cause(Thread.currentThread().getStackTrace());

    private final ChunkLoadTracker tracker;

    public Forge1710ChunkLoadListener(ChunkLoadTracker tracker) {
        this.tracker = tracker;
    }

    @SubscribeEvent
    public void onLoad(ChunkEvent.Load event) {
        World world = event.world;
        if (!world.isRemote) {
            Chunk chunk = event.getChunk();
            this.tracker.onLoad(world.provider.dimensionId, world.provider.getDimensionName(), chunk.xPosition, chunk.zPosition, CAUSE);
        }
    }

    @SubscribeEvent
    public void onUnload(ChunkEvent.Unload event) {
        World world = event.world;
        if (!world.isRemote) {
            Chunk chunk = event.getChunk();
            this.tracker.onUnload(world.provider.dimensionId, world.provider.getDimensionName(), chunk.xPosition, chunk.zPosition);
        }
    }
}
