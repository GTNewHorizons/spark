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

import me.lucko.spark.common.util.TemporaryFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class Forge1710LegacyFilesTest {

    private static final String SPARK_CONFIG = "{\"trustedKeys\":[\"abc\"]}";
    private static final String ACTIVITY_LOG = "[{\"user\":{\"type\":\"player\",\"name\":\"x\"},\"time\":1,\"type\":\"Profiler\",\"data\":{\"type\":\"url\",\"value\":\"u\"}}]";

    @Test
    public void movesSparkFilesAndRemovesOldTempFolders(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        write(config.resolve("activity.json"), ACTIVITY_LOG);
        new TemporaryFiles(config.resolve("tmp")); // creates the folder with spark's about.txt
        write(config.resolve("tmp").resolve("spark-123-profile-data.jfr.tmp"), "x");
        new TemporaryFiles(config.resolve("tmp-client"));
        Path spark = config.resolve("spark");

        assertEquals(4, Forge1710LegacyFiles.migrate(config, spark).size());

        assertEquals(SPARK_CONFIG, read(spark.resolve("config.json")));
        assertEquals(ACTIVITY_LOG, read(spark.resolve("activity.json")));
        assertFalse(Files.exists(config.resolve("config.json")));
        assertFalse(Files.exists(config.resolve("activity.json")));
        assertFalse(Files.exists(config.resolve("tmp")));
        assertFalse(Files.exists(config.resolve("tmp-client")));
    }

    @Test
    public void leavesOtherModsFilesAlone(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), "{\"someOtherMod\":true}");
        write(config.resolve("activity.json"), "not json");
        write(config.resolve("tmp").resolve("data.bin"), "x");
        Path spark = config.resolve("spark");

        assertTrue(Forge1710LegacyFiles.migrate(config, spark).isEmpty());

        assertTrue(Files.exists(config.resolve("config.json")));
        assertTrue(Files.exists(config.resolve("activity.json")));
        assertTrue(Files.exists(config.resolve("tmp").resolve("data.bin")));
        assertFalse(Files.exists(spark));
    }

    @Test
    public void neverOverwritesNewFiles(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        Path spark = config.resolve("spark");
        write(spark.resolve("config.json"), "{\"viewerUrl\":\"new\"}");

        assertTrue(Forge1710LegacyFiles.migrate(config, spark).isEmpty());

        assertEquals("{\"viewerUrl\":\"new\"}", read(spark.resolve("config.json")));
        assertEquals(SPARK_CONFIG, read(config.resolve("config.json")));
    }

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path file) throws Exception {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }
}
