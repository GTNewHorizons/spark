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

import com.google.common.collect.ImmutableSet;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Older builds kept spark's files directly in {@code config/}; they now live in {@code config/spark/}.
 * Only files that are recognisably spark's are touched, since names like {@code config.json} are generic.
 */
public final class Forge1710LegacyFiles {

    private static final Set<String> CONFIG_KEYS = ImmutableSet.of(
            "viewerUrl", "bytebinUrl", "bytesocksHost", "disableResponseBroadcast", "trustedKeys",
            "backgroundProfiler", "backgroundProfilerEngine", "backgroundProfilerInterval",
            "backgroundProfilerThreadDumper", "backgroundProfilerThreadGrouper", "_marker_background_profiler_failed"
    );
    private static final String TMP_README_FIRST_LINE = "# What is this directory?";

    private Forge1710LegacyFiles() {
    }

    /**
     * Moves spark's old files from {@code configDir} into {@code sparkDir} and removes its old temp folders.
     *
     * @return a description of each change, for logging
     */
    public static List<String> migrate(Path configDir, Path sparkDir) throws IOException {
        List<String> changes = new ArrayList<>();
        moveIf(configDir.resolve("config.json"), sparkDir, Forge1710LegacyFiles::isSparkConfig, changes);
        moveIf(configDir.resolve("activity.json"), sparkDir, Forge1710LegacyFiles::isActivityLog, changes);
        for (String tmp : new String[]{"tmp", "tmp-client"}) {
            Path dir = configDir.resolve(tmp);
            if (isSparkTmpDir(dir)) {
                deleteRecursively(dir);
                changes.add("deleted old temp folder " + dir);
            }
        }
        return changes;
    }

    private static void moveIf(Path file, Path sparkDir, Predicate<JsonElement> check, List<String> changes) throws IOException {
        Path target = sparkDir.resolve(file.getFileName());
        if (!Files.isRegularFile(file) || Files.exists(target) || !check.test(readJson(file))) {
            return;
        }
        Files.createDirectories(sparkDir);
        Files.move(file, target);
        changes.add("moved " + file + " to " + target);
    }

    private static JsonElement readJson(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return new JsonParser().parse(reader);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isSparkConfig(JsonElement json) {
        return json != null && json.isJsonObject() && json.getAsJsonObject().entrySet().stream().anyMatch(e -> CONFIG_KEYS.contains(e.getKey()));
    }

    private static boolean isActivityLog(JsonElement json) {
        if (json == null || !json.isJsonArray()) {
            return false;
        }
        for (JsonElement element : json.getAsJsonArray()) {
            if (!element.isJsonObject()) {
                return false;
            }
            JsonObject object = element.getAsJsonObject();
            if (!object.has("user") || !object.has("time") || !object.has("type")) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSparkTmpDir(Path dir) throws IOException {
        Path readme = dir.resolve("about.txt");
        if (!Files.isRegularFile(readme)) {
            return false;
        }
        try (Stream<String> lines = Files.lines(readme, StandardCharsets.UTF_8)) {
            return lines.findFirst().map(TMP_README_FIRST_LINE::equals).orElse(false);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(dir)) {
            paths = walk.sorted(Comparator.reverseOrder()).collect(Collectors.toList());
        }
        for (Path path : paths) {
            Files.deleteIfExists(path);
        }
    }
}
