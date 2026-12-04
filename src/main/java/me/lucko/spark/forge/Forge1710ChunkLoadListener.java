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
import cpw.mods.fml.relauncher.ReflectionHelper;
import me.lucko.spark.common.platform.world.BukkitUnloadQueue;
import me.lucko.spark.common.platform.world.ChunkLoadTracker;
import me.lucko.spark.common.platform.world.UnloadQueue;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import java.lang.reflect.Field;
import java.util.Set;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

/**
 * GTNH: reports the server's chunk loads and unloads to a {@link ChunkLoadTracker}, and the chunks queued to unload
 * through a wrapper around each world's unload queue. Register on MinecraftForge.EVENT_BUS.
 */
public final class Forge1710ChunkLoadListener {
    private static final Supplier<String> CAUSE = () -> ChunkLoadTracker.cause(Thread.currentThread().getStackTrace());
    private static final Supplier<String> UNLOAD_CAUSE = () -> ChunkLoadTracker.unloadCause(Thread.currentThread().getStackTrace());
    private static Field unloadQueue;

    private final ChunkLoadTracker tracker;

    public Forge1710ChunkLoadListener(ChunkLoadTracker tracker) {
        this.tracker = tracker;
    }

    @SubscribeEvent
    public void onLoad(ChunkEvent.Load event) {
        World world = event.world;
        if (!world.isRemote) {
            Chunk chunk = event.getChunk();
            this.tracker.onLoad(world.provider.dimensionId, Forge1710TickDetails.worldName(world), chunk.xPosition, chunk.zPosition, CAUSE);
        }
    }

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        if (event.world instanceof WorldServer) {
            watchUnloadQueue((WorldServer) event.world);
        }
    }

    /** Wraps the world's unload queue; worlds loaded later are wrapped as they load. */
    @SuppressWarnings("unchecked")
    public void watchUnloadQueue(WorldServer world) {
        ChunkProviderServer provider = world.theChunkProviderServer;
        if (provider == null) {
            return;
        }
        try {
            if (unloadQueue == null) {
                unloadQueue = ReflectionHelper.findField(ChunkProviderServer.class, "chunksToUnload", "field_73248_b");
            }
            int dimension = world.provider.dimensionId;
            LongConsumer listener = key -> this.tracker.onUnloadQueued(dimension, (int) key, (int) (key >> 32), UNLOAD_CAUSE);
            Object queue = unloadQueue.get(provider);
            Object wrapped = queue instanceof Set
                    ? UnloadQueue.wrap((Set<Long>) queue, listener)
                    : BukkitUnloadQueue.wrap(queue, listener); // Thermos and other Bukkit hybrids
            if (wrapped != null) {
                unloadQueue.set(provider, wrapped);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            // no unload causes for this world; loads are still counted
        }
    }

    @SubscribeEvent
    public void onUnload(ChunkEvent.Unload event) {
        World world = event.world;
        if (!world.isRemote) {
            Chunk chunk = event.getChunk();
            this.tracker.onUnload(world.provider.dimensionId, Forge1710TickDetails.worldName(world), chunk.xPosition, chunk.zPosition);
        }
    }
}
