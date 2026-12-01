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

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import me.lucko.spark.common.util.AtomicFiles;
import me.lucko.spark.common.util.log.SparkStaticLogger;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.logging.Level;

public class FileConfiguration implements Configuration {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Path file;
    private JsonObject root;
    /** The file exists but couldn't be read: run on defaults and never overwrite it, so the user can fix it */
    private boolean unreadable;

    public FileConfiguration(Path file) {
        this.file = file;
        load();
    }

    @Override
    public void load() {
        JsonObject root = null;
        boolean unreadable = false;
        if (Files.exists(this.file)) {
            try (BufferedReader reader = Files.newBufferedReader(this.file, StandardCharsets.UTF_8)) {
                JsonElement element = new JsonParser().parse(reader);
                if (element.isJsonObject()) {
                    root = element.getAsJsonObject();
                } else if (!element.isJsonNull()) { // an empty file is fine
                    throw new JsonParseException("expected a JSON object");
                }
            } catch (IOException | JsonParseException e) {
                unreadable = true;
                SparkStaticLogger.log(Level.WARNING, "Could not read " + this.file + ", using default settings until it is fixed: " + e);
            }
        }
        if (root == null) {
            root = new JsonObject();
            root.addProperty("_header", "spark configuration file - https://spark.lucko.me/docs/Configuration");
        }
        this.root = root;
        this.unreadable = unreadable;
    }

    @Override
    public void save() {
        if (this.unreadable) {
            return;
        }
        try {
            AtomicFiles.write(this.file, GSON.toJson(this.root));
        } catch (IOException e) {
            SparkStaticLogger.log(Level.WARNING, "Could not save " + this.file, e);
        }
    }

    @Override
    public String getString(String path, String def) {
        JsonElement el = this.root.get(path);
        if (el == null || !el.isJsonPrimitive()) {
            return def;
        }

        return el.getAsJsonPrimitive().getAsString();
    }

    @Override
    public boolean getBoolean(String path, boolean def) {
        JsonElement el = this.root.get(path);
        if (el == null || !el.isJsonPrimitive()) {
            return def;
        }

        JsonPrimitive val = el.getAsJsonPrimitive();
        return val.isBoolean() ? val.getAsBoolean() : def;
    }

    @Override
    public int getInteger(String path, int def) {
        JsonElement el = this.root.get(path);
        if (el == null || !el.isJsonPrimitive()) {
            return def;
        }

        JsonPrimitive val = el.getAsJsonPrimitive();
        return val.isNumber() ? val.getAsInt() : def;
    }

    @Override
    public List<String> getStringList(String path) {
        JsonElement el = this.root.get(path);
        if (el == null || !el.isJsonArray()) {
            return Collections.emptyList();
        }

        List<String> list = new ArrayList<>();
        for (JsonElement child : el.getAsJsonArray()) {
            if (child.isJsonPrimitive()) {
                list.add(child.getAsJsonPrimitive().getAsString());
            }
        }
        return list;
    }

    @Override
    public void setString(String path, String value) {
        this.root.add(path, new JsonPrimitive(value));
    }

    @Override
    public void setBoolean(String path, boolean value) {
        this.root.add(path, new JsonPrimitive(value));
    }

    @Override
    public void setInteger(String path, int value) {
        this.root.add(path, new JsonPrimitive(value));
    }

    @Override
    public void setStringList(String path, List<String> value) {
        JsonArray array = new JsonArray();
        for (String str : value) {
            array.add(new JsonPrimitive(str)); // JsonArray.add(String) needs Gson 2.4, 1.7.10 on Java 8 has 2.2.4
        }
        this.root.add(path, array);
    }

    @Override
    public boolean contains(String path) {
        return this.root.has(path);
    }

    @Override
    public void remove(String path) {
        this.root.remove(path);
    }

}
