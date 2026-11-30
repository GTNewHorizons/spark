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


import me.lucko.spark.common.monitor.ping.PlayerPingProvider;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class Forge1710PlayerPingProvider implements PlayerPingProvider {
    private final MinecraftServer server;
    // the player list is a plain ArrayList owned by the server thread; async readers get this snapshot
    private volatile Map<String, Integer> snapshot = Collections.emptyMap();

    public Forge1710PlayerPingProvider(MinecraftServer server) {
        this.server = server;
    }

    /** Server thread only. */
    public void update() {
        Map<String, Integer> pings = new HashMap<>();
        for (Object entry : this.server.getConfigurationManager().playerEntityList) {
            EntityPlayerMP player = (EntityPlayerMP) entry;
            pings.put(player.getGameProfile().getName(), player.ping);
        }
        this.snapshot = Collections.unmodifiableMap(pings);
    }

    @Override
    public Map<String, Integer> poll() {
        return this.snapshot;
    }
}
