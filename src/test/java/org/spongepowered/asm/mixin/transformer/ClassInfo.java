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

package org.spongepowered.asm.mixin.transformer;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Test stand-in for Mixin's ClassInfo: only the static cache lookup spark calls reflectively.
 */
public final class ClassInfo {
    private static final Set<String> PROCESSED = ConcurrentHashMap.newKeySet();
    private static final ClassInfo INSTANCE = new ClassInfo();

    private ClassInfo() {
    }

    /** Marks a class as one Mixin applied mixins to. */
    public static void markProcessed(String className) {
        PROCESSED.add(className.replace('.', '/'));
    }

    public static ClassInfo fromCache(String className) {
        return PROCESSED.contains(className.replace('.', '/')) ? INSTANCE : null;
    }
}
