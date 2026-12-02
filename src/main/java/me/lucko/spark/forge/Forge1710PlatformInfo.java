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

import me.lucko.spark.common.platform.PlatformInfo;
import net.minecraftforge.common.ForgeVersion;

public class Forge1710PlatformInfo implements PlatformInfo {
    private final Type type;
    private volatile String brand;

    public Forge1710PlatformInfo(Type type) {
        this.type = type;
    }

    @Override
    public Type getType() {
        return this.type;
    }

    @Override
    public String getName() {
        return "Forge";
    }

    // GTNH: the pack version shows on spark.lucko.me, which displays the brand
    @Override
    public String getBrand() {
        String brand = this.brand;
        if (brand == null) {
            this.brand = brand = brand(readPackVersion());
        }
        return brand;
    }

    static String brand(String packVersion) {
        if (packVersion == null || packVersion.trim().isEmpty()) {
            return "Forge";
        }
        return "Forge (GTNH " + packVersion.trim() + ")";
    }

    // Same as GTNHLib's ResourcePackUpdateChecker: NH Coremod 2.9.26+ loads the window title's version from
    // config/DreamCoreMod.properties (written by the pack builder, editable, kept on in-place updates) into
    // DreamCoreMod; older ones only have the major.minor line in Refstrings.
    private static String readPackVersion() {
        String version = readStaticString("com.dreammaster.coremod.DreamCoreMod", "displayedModpackVersion");
        return version != null ? version : readStaticString("com.dreammaster.lib.Refstrings", "MODPACKPACK_VERSION");
    }

    static String readStaticString(String className, String fieldName) {
        try {
            Object value = Class.forName(className).getField(fieldName).get(null);
            return value instanceof String ? (String) value : null;
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    @Override
    public String getVersion() {
        return ForgeVersion.getVersion();
    }

    @Override
    public String getMinecraftVersion() {
        return "1.7.10";
    }
}
