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

package me.lucko.spark.common.util.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class FileConfigurationTest {

    @Test
    public void testSaveLoad(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("spark").resolve("config.json");

        FileConfiguration config = new FileConfiguration(file);
        config.setString("viewerUrl", "https://example.com/");
        config.setBoolean("backgroundProfiler", false);
        config.save();

        FileConfiguration reloaded = new FileConfiguration(file);
        assertEquals("https://example.com/", reloaded.getString("viewerUrl", null));
        assertEquals(false, reloaded.getBoolean("backgroundProfiler", true));

        try (Stream<Path> files = Files.list(file.getParent())) {
            assertEquals(Collections.singletonList(file), files.collect(Collectors.toList()));
        }
    }

    @Test
    public void testEmptyFileUsesDefaultsAndCanBeSaved(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("config.json");
        Files.createFile(file);

        FileConfiguration config = new FileConfiguration(file);
        config.setBoolean("backgroundProfiler", false);
        config.save();

        assertEquals(false, new FileConfiguration(file).getBoolean("backgroundProfiler", true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"viewerUrl\": \"https://example.com/\",", "[\"viewerUrl\"]", "not json"})
    public void testUnreadableFileUsesDefaultsAndIsKept(String content, @TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("config.json");
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));

        FileConfiguration config = new FileConfiguration(file);
        assertEquals("default", config.getString("viewerUrl", "default"));
        assertTrue(config.getStringList("trustedKeys").isEmpty());

        // the user's file is left for them to fix
        config.setBoolean("backgroundProfiler", true);
        config.save();
        assertEquals(content, new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
    }
}
