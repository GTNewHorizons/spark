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
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.relauncher.Side;
import net.minecraft.server.MinecraftServer;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * GTNH: the worlds that ticked in the server tick running now, from their world tick events, each with the ring Forge
 * times it into (a world unloaded at the tick's end has lost it by then). Registered once, as the server starts:
 * registering while the event bus dispatches can leave a listener out of its cache. Used on the server thread only.
 */
public final class Forge1710WorldTicks {
    private final MinecraftServer server;
    private final AtomicInteger users = new AtomicInteger(); // the profiles running that want them
    private final Map<Integer, long[]> times = new HashMap<>(); // by dimension
    private final Map<Integer, String> names = new HashMap<>();

    public Forge1710WorldTicks(MinecraftServer server) {
        this.server = server;
    }

    void open() {
        this.users.incrementAndGet();
    }

    void close() {
        this.users.decrementAndGet();
    }

    /** A server tick starts: the last one's worlds are dropped. */
    void startTick() {
        this.times.clear();
        this.names.clear();
    }

    /** Each world that ticked so far, by dimension: its {@code worldTickTimes} ring. */
    Map<Integer, long[]> times() {
        return this.times;
    }

    Map<Integer, String> names() {
        return this.names;
    }

    @SubscribeEvent
    public void onWorldTick(TickEvent.WorldTickEvent e) {
        if (e.phase == TickEvent.Phase.END && e.side == Side.SERVER && this.users.get() > 0) {
            int dimension = e.world.provider.dimensionId;
            long[] ring = this.server.worldTickTimes.get(dimension);
            if (ring != null) {
                this.times.put(dimension, ring);
                this.names.put(dimension, Forge1710TickDetails.worldName(e.world));
            }
        }
    }
}
