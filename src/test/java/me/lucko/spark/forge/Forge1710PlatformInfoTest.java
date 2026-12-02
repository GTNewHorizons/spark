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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

public class Forge1710PlatformInfoTest {

    public static String version = "2.10.x (Daily 123) - 2026-11-20";
    public static Integer notAString = 1;

    @Test
    public void brandNamesThePackVersion() {
        assertEquals("Forge (GTNH 2.8.0)", Forge1710PlatformInfo.brand(" 2.8.0 "));
        assertEquals("Forge", Forge1710PlatformInfo.brand(null));
        assertEquals("Forge", Forge1710PlatformInfo.brand(" "));
    }

    @Test
    public void readsStaticStringsByName() {
        String cls = Forge1710PlatformInfoTest.class.getName();
        assertEquals(version, Forge1710PlatformInfo.readStaticString(cls, "version"));
        assertNull(Forge1710PlatformInfo.readStaticString(cls, "notAString"));
        assertNull(Forge1710PlatformInfo.readStaticString(cls, "missing"));
        assertNull(Forge1710PlatformInfo.readStaticString("com.dreammaster.coremod.DreamCoreMod", "displayedModpackVersion"));
    }
}
