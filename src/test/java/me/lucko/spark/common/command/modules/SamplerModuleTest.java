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

package me.lucko.spark.common.command.modules;

import com.google.common.collect.ImmutableMap;
import me.lucko.spark.common.SparkPlatform;
import me.lucko.spark.common.sampler.Sampler;
import me.lucko.spark.test.plugin.TestCommandSender;
import me.lucko.spark.test.plugin.TestSparkPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SamplerModuleTest {

    private static void run(SparkPlatform platform, String... args) throws Exception {
        platform.executeCommand(TestCommandSender.INSTANCE, args).get(30, TimeUnit.SECONDS);
    }

    @Test
    public void testBackgroundProfilerComesBackAfterCancel(@TempDir Path directory) throws Exception {
        ImmutableMap<String, String> config = ImmutableMap.of("backgroundProfiler", "true", "backgroundProfilerEngine", "java");
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory, config)) {
            SparkPlatform platform = plugin.platform();
            Sampler background = platform.getSamplerContainer().getActiveSampler();
            assertNotNull(background);
            assertTrue(background.isRunningInBackground());

            // a profiler someone started replaces it while it runs
            run(platform, "profiler", "start", "--force-java-sampler");
            Sampler started = platform.getSamplerContainer().getActiveSampler();
            assertNotNull(started);
            assertFalse(started.isRunningInBackground());
            assertFalse(platform.getBackgroundSamplerManager().restartBackgroundSampler()); // one is running

            // cancelling it brings the background profiler back
            run(platform, "profiler", "cancel");
            Sampler restarted = platform.getSamplerContainer().getActiveSampler();
            assertNotNull(restarted);
            assertTrue(restarted.isRunningInBackground());

            // cancelling the background profiler itself turns it off
            run(platform, "profiler", "cancel");
            assertNull(platform.getSamplerContainer().getActiveSampler());
        }
    }

    @Test
    public void testRejectedStartKeepsBackgroundProfiler(@TempDir Path directory) throws Exception {
        ImmutableMap<String, String> config = ImmutableMap.of("backgroundProfiler", "true", "backgroundProfilerEngine", "java");
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory, config)) {
            SparkPlatform platform = plugin.platform();
            Sampler background = platform.getSamplerContainer().getActiveSampler();
            assertNotNull(background);

            run(platform, "profiler", "start", "--timeout", "5");
            assertSame(background, platform.getSamplerContainer().getActiveSampler());

            run(platform, "profiler", "start", "--alloc", "--lock");
            assertSame(background, platform.getSamplerContainer().getActiveSampler());
        }
    }

    @Test
    public void testBackgroundProfilerDoesNotRestartAfterDisable(@TempDir Path directory) {
        ImmutableMap<String, String> config = ImmutableMap.of("backgroundProfiler", "true", "backgroundProfilerEngine", "java");
        SparkPlatform platform;
        try (TestSparkPlugin plugin = new TestSparkPlugin(directory, config)) {
            platform = plugin.platform();
            assertNotNull(platform.getSamplerContainer().getActiveSampler());
        }

        // e.g. a timed profile whose upload finishes after the world was left
        assertFalse(platform.getBackgroundSamplerManager().restartBackgroundSampler());
        assertNull(platform.getSamplerContainer().getActiveSampler());
    }
}
