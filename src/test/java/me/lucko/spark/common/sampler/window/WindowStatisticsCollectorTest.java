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


package me.lucko.spark.common.sampler.window;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WindowStatisticsCollectorTest {

    @Test
    public void dropsTheStartTimesOfPrunedWindows() {
        WindowStatisticsCollector collector = new WindowStatisticsCollector(null);
        int last = 10 * ProfilingWindowUtils.HISTORY_SIZE;
        for (int window = 1; window <= last; window++) {
            collector.recordWindowStartTime(window);
            collector.pruneStatistics(ProfilingWindowUtils.keepHistoryBefore(window));
        }
        assertFalse(collector.hasStartTime(1));
        assertFalse(collector.hasStartTime(last - ProfilingWindowUtils.HISTORY_SIZE - 1));
        assertTrue(collector.hasStartTime(last - ProfilingWindowUtils.HISTORY_SIZE)); // the kept history
        assertTrue(collector.hasStartTime(last));
    }
}
