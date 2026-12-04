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
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import me.lucko.spark.common.tick.SimpleTickReporter;
import me.lucko.spark.common.tick.TickReporter;

public class Forge1710TickReporter extends SimpleTickReporter implements TickReporter {
    // A tick runs from the first START handler to the last END handler. FML calls the listeners of a tick event before
    // those of its parent TickEvent at the same priority, and mods listen to either (AE2's grid update is a TickEvent
    // END handler): so the start on the tick event at HIGHEST, the end on TickEvent at LOWEST. That is after every END
    // handler but other LOWEST TickEvent ones registered later: spark registers as the server starts, after most mods.

    private final Object listener;

    public Forge1710TickReporter(TickEvent.Type type) {
        this.listener = type == TickEvent.Type.SERVER ? new ServerTicks(this) : new ClientTicks(this);
    }

    @Override
    public void start() {
        FMLCommonHandler.instance().bus().register(this.listener);
    }

    @Override
    public void close() {
        FMLCommonHandler.instance().bus().unregister(this.listener);
        super.close();
    }

    // public: FML's generated event handlers call these directly
    public static final class ServerTicks {
        private final Forge1710TickReporter reporter;

        ServerTicks(Forge1710TickReporter reporter) {
            this.reporter = reporter;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onStart(TickEvent.ServerTickEvent e) {
            if (e.phase == TickEvent.Phase.START) {
                this.reporter.onStart();
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onEnd(TickEvent e) {
            if (e.type == TickEvent.Type.SERVER && e.phase == TickEvent.Phase.END) {
                this.reporter.onEnd();
            }
        }
    }

    public static final class ClientTicks {
        private final Forge1710TickReporter reporter;

        ClientTicks(Forge1710TickReporter reporter) {
            this.reporter = reporter;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onStart(TickEvent.ClientTickEvent e) {
            if (e.phase == TickEvent.Phase.START) {
                this.reporter.onStart();
            }
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void onEnd(TickEvent e) {
            if (e.type == TickEvent.Type.CLIENT && e.phase == TickEvent.Phase.END) {
                this.reporter.onEnd();
            }
        }
    }

}
