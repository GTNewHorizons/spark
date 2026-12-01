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

package me.lucko.spark.common.activitylog;

import me.lucko.spark.common.command.sender.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class ActivityLogTest {

    private static final CommandSender.Data USER = new CommandSender.Data("Test", UUID.fromString("5937921d-7051-45e1-bac7-3bbfdc12444f"));

    @Test
    public void testSaveLoad(@TempDir Path tempDir) throws IOException {
        long time = System.currentTimeMillis();

        ActivityLog log = new ActivityLog(tempDir.resolve("activity-log.json"));
        log.addToLog(Activity.fileActivity(USER, time, "Profiler", "path/to/profile.sparkprofile"));
        log.addToLog(Activity.urlActivity(USER, time, "Profiler", "https://spark.lucko.me/abcd"));
        log.save();

        ActivityLog log2 = new ActivityLog(tempDir.resolve("activity-log.json"));
        log2.load();

        // check the log contents
        assertEquals(
                log.getLog().stream().map(Activity::serialize).collect(Collectors.toList()),
                log2.getLog().stream().map(Activity::serialize).collect(Collectors.toList())
        );

        // saving goes through a temporary file that doesn't stay behind
        try (Stream<Path> files = Files.list(tempDir)) {
            assertEquals(Collections.singletonList(tempDir.resolve("activity-log.json")), files.collect(Collectors.toList()));
        }
    }

    @Test
    public void testSharedLogKeepsEveryPlatformsEntries(@TempDir Path tempDir) {
        long time = System.currentTimeMillis();
        Path file = tempDir.resolve("spark").resolve("activity.json");

        // client and integrated server
        ActivityLog client = ActivityLog.shared(file);
        ActivityLog server = ActivityLog.shared(tempDir.resolve("spark").resolve("..").resolve("spark").resolve("activity.json"));
        assertSame(client, server);

        client.addToLog(Activity.urlActivity(USER, time, "Profiler", "https://spark.lucko.me/client"));
        server.addToLog(Activity.urlActivity(USER, time, "Health report", "https://spark.lucko.me/server"));

        ActivityLog reloaded = new ActivityLog(file);
        reloaded.load();
        assertEquals(2, reloaded.getLog().size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"[{\"user\":", "not json", "{}", ""})
    public void testUnreadableFileStartsEmpty(String content, @TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("activity-log.json");
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));

        ActivityLog log = new ActivityLog(file);
        log.load();
        assertTrue(log.getLog().isEmpty());

        log.addToLog(Activity.urlActivity(USER, System.currentTimeMillis(), "Profiler", "https://spark.lucko.me/abcd"));
        ActivityLog reloaded = new ActivityLog(file);
        reloaded.load();
        assertEquals(1, reloaded.getLog().size());
    }

}
