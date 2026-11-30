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
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

public class Forge1710LegacyFilesTest {

    private static final String SPARK_CONFIG = "{\"trustedKeys\":[\"abc\"]}";
    private static final String ACTIVITY_LOG = "[{\"user\":{\"type\":\"player\",\"name\":\"x\",\"uniqueId\":\"00000000-0000-0000-0000-000000000000\"},"
            + "\"time\":1,\"type\":\"Profiler\",\"data\":{\"type\":\"url\",\"value\":\"u\"}}]";
    private static final BiConsumer<String, IOException> NO_FAILURES = (message, e) -> fail(message, e);

    @Test
    public void movesSparkFilesAndRemovesOldTempFolders(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        write(config.resolve("activity.json"), ACTIVITY_LOG);
        new TemporaryFiles(config.resolve("tmp")); // creates the folder with spark's about.txt
        write(config.resolve("tmp").resolve("spark-1a2b-profile-data.jfr.tmp"), "x");
        new TemporaryFiles(config.resolve("tmp-client"));
        Path spark = config.resolve("spark");

        assertEquals(4, Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES).size());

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
        write(config.resolve("activity.json"), "[{\"user\":{\"type\":\"player\",\"name\":\"x\"},\"time\":1,\"type\":\"Profiler\"}]");
        write(config.resolve("tmp").resolve("about.txt"), "# What is this directory?\n\nSomething else.\n");
        write(config.resolve("tmp").resolve("nested").resolve("unrelated.bin"), "x");
        Path spark = config.resolve("spark");

        assertTrue(Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES).isEmpty());

        assertTrue(Files.exists(config.resolve("config.json")));
        assertTrue(Files.exists(config.resolve("activity.json")));
        assertTrue(Files.exists(config.resolve("tmp").resolve("about.txt")));
        assertTrue(Files.exists(config.resolve("tmp").resolve("nested").resolve("unrelated.bin")));
        assertFalse(Files.exists(spark));
    }

    @Test
    public void leavesEmptyOrLooseActivityLogs(@TempDir Path config) throws Exception {
        Path spark = config.resolve("spark");
        for (String log : new String[]{
                "[]",
                ACTIVITY_LOG.replace("\"time\":1", "\"time\":1,\"extra\":2"),
                ACTIVITY_LOG.replace("\"player\"", "\"robot\""),
                ACTIVITY_LOG.replace("\"value\":\"u\"", "\"value\":{}")
        }) {
            write(config.resolve("activity.json"), log);
            assertTrue(Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES).isEmpty(), log);
        }
    }

    @Test
    public void keepsOtherFilesInOldTempFolders(@TempDir Path config) throws Exception {
        new TemporaryFiles(config.resolve("tmp"));
        write(config.resolve("tmp").resolve("spark-1a2b-libasyncProfiler.so.tmp"), "x");
        write(config.resolve("tmp").resolve("unrelated.bin"), "x");

        assertEquals(1, Forge1710LegacyFiles.migrate(config, config.resolve("spark"), true, NO_FAILURES).size());

        assertFalse(Files.exists(config.resolve("tmp").resolve("about.txt")));
        assertFalse(Files.exists(config.resolve("tmp").resolve("spark-1a2b-libasyncProfiler.so.tmp")));
        assertTrue(Files.exists(config.resolve("tmp").resolve("unrelated.bin")));
    }

    @Test
    public void neverOverwritesNewFiles(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        Path spark = config.resolve("spark");
        write(spark.resolve("config.json"), "{\"viewerUrl\":\"new\"}");

        assertTrue(Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES).isEmpty());

        assertEquals("{\"viewerUrl\":\"new\"}", read(spark.resolve("config.json")));
        assertEquals(SPARK_CONFIG, read(config.resolve("config.json")));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS) // FileInputStream blocks renames only on Windows
    public void copiesConfigThatCannotBeMoved(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        Path spark = config.resolve("spark");

        assumeOpenFilesBlockRenames(config);

        List<String> changes;
        try (FileInputStream held = new FileInputStream(config.resolve("config.json").toFile())) {
            changes = Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES);
        }

        assertEquals(1, changes.size());
        assertTrue(changes.get(0).startsWith("copied"), changes.get(0));
        assertEquals(SPARK_CONFIG, read(spark.resolve("config.json")));
        assertTrue(Files.exists(config.resolve("config.json")));
        try (java.util.stream.Stream<Path> files = Files.list(spark)) {
            assertEquals(1, files.count()); // no staging file left
        }
    }

    @Test
    public void keepsExistingPartialFile(@TempDir Path config) throws Exception {
        assumeWindows();
        write(config.resolve("config.json"), SPARK_CONFIG);
        Path spark = config.resolve("spark");
        write(spark.resolve("config.json.partial"), "mine");

        try (FileInputStream held = new FileInputStream(config.resolve("config.json").toFile())) {
            Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES);
        }

        assertEquals("mine", read(spark.resolve("config.json.partial")));
        assertEquals(SPARK_CONFIG, read(spark.resolve("config.json")));
    }

    @Test
    public void staysInConfigWhenConfigCannotBeMoved(@TempDir Path config) throws Exception {
        write(config.resolve("config.json"), SPARK_CONFIG);
        write(config.resolve("activity.json"), ACTIVITY_LOG);
        Path spark = config.resolve("spark");
        write(spark, "not a folder"); // nothing can be created in it

        List<String> failures = new ArrayList<>();
        assertTrue(Forge1710LegacyFiles.migrate(config, spark, true, (message, e) -> failures.add(message)).isEmpty());

        assertEquals(1, failures.size());
        assertTrue(Forge1710LegacyFiles.hasUnmovedConfig(config, spark));
        assertTrue(Files.exists(config.resolve("activity.json")));
    }

    @Test
    public void skipsLinkedTempFolders(@TempDir Path config, @TempDir Path elsewhere) throws Exception {
        new TemporaryFiles(elsewhere);
        write(elsewhere.resolve("spark-1a2b-profile-data.jfr.tmp"), "x");
        Path link = config.resolve("tmp");
        assumeTrue(link(link, elsewhere), "cannot create a symlink or junction here");
        try {
            assertTrue(Forge1710LegacyFiles.migrate(config, config.resolve("spark"), true, NO_FAILURES).isEmpty());
        } finally {
            Files.delete(link); // removes the link only; @TempDir cleanup can't handle junctions
        }

        assertTrue(Files.exists(elsewhere.resolve("about.txt")));
        assertTrue(Files.exists(elsewhere.resolve("spark-1a2b-profile-data.jfr.tmp")));
    }

    @Test
    public void serversLeaveTheClientTempFolder(@TempDir Path config) throws Exception {
        new TemporaryFiles(config.resolve("tmp-client"));

        assertTrue(Forge1710LegacyFiles.migrate(config, config.resolve("spark"), false, NO_FAILURES).isEmpty());

        assertTrue(Files.exists(config.resolve("tmp-client").resolve("about.txt")));
    }

    @Test
    public void copiesLinkedConfigAndKeepsTheLink(@TempDir Path config) throws Exception {
        write(config.resolve("shared.json"), SPARK_CONFIG);
        Path link = config.resolve("config.json");
        try {
            Files.createSymbolicLink(link, link.getParent().relativize(config.resolve("shared.json")));
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "cannot create a symlink here");
        }
        Path spark = config.resolve("spark");

        assertEquals(1, Forge1710LegacyFiles.migrate(config, spark, true, NO_FAILURES).size());

        assertEquals(SPARK_CONFIG, read(spark.resolve("config.json")));
        assertTrue(Files.isSymbolicLink(link));
        assertFalse(Files.isSymbolicLink(spark.resolve("config.json")));
    }

    private static boolean link(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
            return true;
        } catch (IOException | UnsupportedOperationException e) {
            if (!System.getProperty("os.name").startsWith("Windows")) {
                return false;
            }
            // junctions need no special rights on Windows
            Process process = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start();
            while (process.getInputStream().read() != -1) {
                // mklink's output isn't needed
            }
            return process.waitFor() == 0 && Files.isDirectory(link);
        }
    }

    private static void assumeWindows() {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"), "FileInputStream blocks renames only on Windows");
    }

    // Some JVMs (JetBrains Runtime) open files with FILE_SHARE_DELETE, so an open file can still be renamed
    private static void assumeOpenFilesBlockRenames(Path dir) throws Exception {
        Path probe = dir.resolve("rename-probe");
        Path renamed = dir.resolve("rename-probe-renamed");
        write(probe, "");
        boolean blocked;
        try (FileInputStream held = new FileInputStream(probe.toFile())) {
            Files.move(probe, renamed);
            blocked = false;
        } catch (IOException e) {
            blocked = true;
        }
        Files.deleteIfExists(probe);
        Files.deleteIfExists(renamed);
        assumeTrue(blocked, "this JVM lets open files be renamed");
    }

    private static void write(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Files.write(file, content.getBytes(StandardCharsets.UTF_8));
    }

    private static String read(Path file) throws Exception {
        return new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
    }
}
