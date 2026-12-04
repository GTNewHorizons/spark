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

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class Forge1710TickReporterTest {

    // FML calls a tick event's listeners before those of its parent TickEvent at the same priority, and mods listen to
    // either (AE2's grid update: TickEvent, END). The tick starts on the tick event at HIGHEST and ends on TickEvent at
    // LOWEST, after every other handler.
    @Test
    public void testListenersSpanTheWholeTick() throws Exception {
        for (Class<?> listener : new Class<?>[]{Forge1710TickReporter.ServerTicks.class, Forge1710TickReporter.ClientTicks.class}) {
            Method start = listener.getMethod("onStart", listener == Forge1710TickReporter.ServerTicks.class
                    ? TickEvent.ServerTickEvent.class : TickEvent.ClientTickEvent.class);
            Method end = listener.getMethod("onEnd", TickEvent.class);
            assertEquals(EventPriority.HIGHEST, start.getAnnotation(SubscribeEvent.class).priority());
            assertEquals(EventPriority.LOWEST, end.getAnnotation(SubscribeEvent.class).priority());
        }
    }

    @Test
    public void testEndOnlyForItsOwnTicks() throws Exception {
        Forge1710TickReporter reporter = new Forge1710TickReporter(TickEvent.Type.SERVER);
        List<Double> durations = new ArrayList<>();
        reporter.addCallback(durations::add);
        Forge1710TickReporter.ServerTicks ticks = new Forge1710TickReporter.ServerTicks(reporter);

        ticks.onStart(new TickEvent.ServerTickEvent(TickEvent.Phase.START));
        ticks.onEnd(new TickEvent.WorldTickEvent(null, TickEvent.Phase.END, null)); // a world's tick: not the end
        ticks.onEnd(new TickEvent.ClientTickEvent(TickEvent.Phase.END));
        assertTrue(durations.isEmpty());
        ticks.onStart(new TickEvent.ServerTickEvent(TickEvent.Phase.END)); // the start listener ignores the end
        assertTrue(durations.isEmpty());
        ticks.onEnd(new TickEvent.ServerTickEvent(TickEvent.Phase.END));
        assertEquals(1, durations.size());
    }

}
