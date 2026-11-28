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
import com.google.gson.JsonPrimitive;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.regex.Pattern;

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
    private static final Set<String> ACTIVITY_KEYS = ImmutableSet.of("user", "time", "type", "data");
    private static final Set<String> ACTIVITY_USER_KEYS = ImmutableSet.of("type", "name", "uniqueId");
    private static final Set<String> ACTIVITY_DATA_KEYS = ImmutableSet.of("type", "value");

    // names TemporaryFiles gives the files spark creates (see AsyncProfilerAccess, AsyncProfilerJob)
    private static final Pattern TMP_FILE = Pattern.compile("spark-[0-9a-f]+-(libasyncProfiler\\.so|profile-data\\.jfr)\\.tmp");
    private static final String TMP_README_FIRST_LINE = "# What is this directory?";
    private static final String TMP_README_LAST_LINE = "tl;dr: spark uses this folder to store some temporary data.";

    private Forge1710LegacyFiles() {
    }

    /**
     * Moves spark's old files from {@code configDir} into {@code sparkDir} and empties its old temp folders.
     * Each step runs on its own, so one failure doesn't stop the others.
     *
     * @param client whether this is a client, which also had {@code tmp-client}
     * @return a description of each change, for logging
     */
    public static List<String> migrate(Path configDir, Path sparkDir, boolean client, BiConsumer<String, IOException> onFailure) {
        List<String> changes = new ArrayList<>();
        moveIf(configDir.resolve("config.json"), sparkDir, Forge1710LegacyFiles::isSparkConfig, changes, onFailure);
        if (hasUnmovedConfig(configDir, sparkDir)) {
            return changes; // spark stays in config/ this time, so leave the rest there too
        }
        moveIf(configDir.resolve("activity.json"), sparkDir, Forge1710LegacyFiles::isActivityLog, changes, onFailure);
        for (String tmp : client ? new String[]{"tmp", "tmp-client"} : new String[]{"tmp"}) {
            Path dir = configDir.resolve(tmp);
            try {
                if (isRealDirectory(configDir, dir) && isSparkTmpDir(dir)) {
                    removeSparkTmpFiles(dir, changes);
                }
            } catch (IOException e) {
                onFailure.accept("Failed to clean up spark's old temp folder " + dir, e);
            }
        }
        return changes;
    }

    /**
     * Whether {@code config.json} in {@code configDir} holds spark settings that weren't moved to {@code sparkDir}
     * (both moving and copying failed), so spark should keep using the old folder for now.
     */
    public static boolean hasUnmovedConfig(Path configDir, Path sparkDir) {
        Path legacy = configDir.resolve("config.json");
        return Files.isRegularFile(legacy) && !Files.exists(sparkDir.resolve("config.json")) && isSparkConfig(readJson(legacy));
    }

    /** False for symlinks and Windows junctions, which may point at files that aren't this instance's. */
    private static boolean isRealDirectory(Path configDir, Path dir) throws IOException {
        if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        return dir.toRealPath().equals(configDir.toRealPath().resolve(dir.getFileName()));
    }

    private static void moveIf(Path file, Path sparkDir, Predicate<JsonElement> check, List<String> changes, BiConsumer<String, IOException> onFailure) {
        Path target = sparkDir.resolve(file.getFileName());
        if (!Files.isRegularFile(file) || Files.exists(target) || !check.test(readJson(file))) {
            return;
        }
        try {
            Files.createDirectories(sparkDir);
            if (Files.isSymbolicLink(file)) {
                // moving would move the link itself, breaking a relative one: copy what it points to instead
                copy(file, target);
                changes.add("copied " + file + " (a link) to " + target + "; edit that copy from now on");
                return;
            }
            try {
                Files.move(file, target);
                changes.add("moved " + file + " to " + target);
            } catch (IOException moveFailed) {
                // e.g. the file is open elsewhere on Windows: copy it so the settings still apply
                copy(file, target);
                changes.add("copied " + file + " to " + target + " (could not move it: " + moveFailed + "); the old file can be deleted");
            }
        } catch (IOException e) {
            onFailure.accept("Failed to move " + file + " to " + target, e);
        }
    }

    private static void copy(Path file, Path target) throws IOException {
        Path partial = Files.createTempFile(target.getParent(), target.getFileName() + ".", ".partial");
        try {
            Files.copy(file, partial, StandardCopyOption.REPLACE_EXISTING);
            Files.move(partial, target);
        } finally {
            Files.deleteIfExists(partial);
        }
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

    /** Exactly what {@code Activity.serialize} writes; anything else might belong to another mod. */
    private static boolean isActivityLog(JsonElement json) {
        if (json == null || !json.isJsonArray() || json.getAsJsonArray().size() == 0) {
            return false;
        }
        for (JsonElement element : json.getAsJsonArray()) {
            JsonObject activity = object(element, ACTIVITY_KEYS, ACTIVITY_KEYS);
            if (activity == null || !isNumber(activity.get("time")) || !isString(activity.get("type"))) {
                return false;
            }
            JsonObject user = object(activity.get("user"), ImmutableSet.of("type", "name"), ACTIVITY_USER_KEYS);
            if (user == null || !isString(user.get("name")) || !isString(user.get("type"))
                    || !ImmutableSet.of("player", "other").contains(user.get("type").getAsString())
                    || (user.has("uniqueId") && !isString(user.get("uniqueId")))) {
                return false;
            }
            JsonObject data = object(activity.get("data"), ACTIVITY_DATA_KEYS, ACTIVITY_DATA_KEYS);
            if (data == null || !isString(data.get("type")) || !isString(data.get("value"))) {
                return false;
            }
        }
        return true;
    }

    private static JsonObject object(JsonElement element, Set<String> required, Set<String> allowed) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (!allowed.contains(entry.getKey())) {
                return null;
            }
        }
        for (String key : required) {
            if (!object.has(key)) {
                return null;
            }
        }
        return object;
    }

    private static boolean isString(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isString();
    }

    private static boolean isNumber(JsonElement element) {
        return element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
    }

    private static boolean isSparkTmpDir(Path dir) throws IOException {
        Path readme = dir.resolve("about.txt");
        if (!Files.isRegularFile(readme)) {
            return false;
        }
        List<String> lines = Files.readAllLines(readme, StandardCharsets.UTF_8);
        return !lines.isEmpty() && lines.get(0).equals(TMP_README_FIRST_LINE) && lines.get(lines.size() - 1).equals(TMP_README_LAST_LINE);
    }

    /** Deletes spark's readme and the temp files spark names itself; the folder goes only if nothing else is left. */
    private static void removeSparkTmpFiles(Path dir, List<String> changes) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir)) {
            for (Path file : files) {
                if (Files.isRegularFile(file) && TMP_FILE.matcher(file.getFileName().toString()).matches()) {
                    Files.delete(file);
                }
            }
        }
        Files.delete(dir.resolve("about.txt"));
        try (DirectoryStream<Path> rest = Files.newDirectoryStream(dir)) {
            if (rest.iterator().hasNext()) {
                changes.add("removed spark's files from " + dir + "; other files were left there");
                return;
            }
        }
        Files.delete(dir);
        changes.add("deleted old temp folder " + dir);
    }
}
