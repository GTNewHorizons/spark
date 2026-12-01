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
import me.lucko.spark.common.tick.AbstractTickHook;
import me.lucko.spark.common.tick.TickHook;

public class Forge1710TickHook extends AbstractTickHook implements TickHook {
    // Listens to the one tick event it needs: a TickEvent listener would also run for every player and world tick.
    private final Object listener;

    public Forge1710TickHook(TickEvent.Type type) {
        this.listener = type == TickEvent.Type.SERVER ? new ServerTicks(this) : new ClientTicks(this);
    }

    void onTick(TickEvent e) {
        if (e.phase == TickEvent.Phase.START) {
            onTick();
        }
    }

    @Override
    public void start() {
        FMLCommonHandler.instance().bus().register(this.listener);
    }

    @Override
    public void close() {
        FMLCommonHandler.instance().bus().unregister(this.listener);
    }

    // public: FML's generated event handlers call these directly
    public static final class ServerTicks {
        private final Forge1710TickHook hook;

        ServerTicks(Forge1710TickHook hook) {
            this.hook = hook;
        }

        @SubscribeEvent
        public void onTick(TickEvent.ServerTickEvent e) {
            this.hook.onTick(e);
        }
    }

    public static final class ClientTicks {
        private final Forge1710TickHook hook;

        ClientTicks(Forge1710TickHook hook) {
            this.hook = hook;
        }

        @SubscribeEvent
        public void onTick(TickEvent.ClientTickEvent e) {
            this.hook.onTick(e);
        }
    }

}
