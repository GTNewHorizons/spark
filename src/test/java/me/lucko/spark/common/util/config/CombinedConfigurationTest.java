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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CombinedConfigurationTest {

    @AfterEach
    public void clearProperties() {
        System.clearProperty("spark.testList");
        System.clearProperty("spark.testString");
    }

    @Test
    public void testSystemPropertiesOverrideTheFile(@TempDir Path tempDir) {
        FileConfiguration file = new FileConfiguration(tempDir.resolve("config.json"));
        file.setString("testString", "file");
        file.setStringList("testList", Collections.singletonList("file"));
        // same order as SparkPlatform
        Configuration config = Configuration.combining(RuntimeConfiguration.SYSTEM_PROPERTIES, RuntimeConfiguration.ENVIRONMENT_VARIABLES, file);

        assertEquals("file", config.getString("testString", null));
        assertEquals(Collections.singletonList("file"), config.getStringList("testList"));

        System.setProperty("spark.testString", "property");
        System.setProperty("spark.testList", "a,b");
        assertEquals("property", config.getString("testString", null));
        assertEquals(Arrays.asList("a", "b"), config.getStringList("testList"));
    }
}
