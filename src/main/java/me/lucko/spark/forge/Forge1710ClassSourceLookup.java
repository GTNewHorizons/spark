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
import cpw.mods.fml.common.InjectedModContainer;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.ModContainer;
import me.lucko.spark.common.sampler.source.ClassSourceLookup;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLDecoder;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Identifies the mod a class comes from by the jar (or classes folder in dev) it was loaded from.
 * Works with both LaunchWrapper and RetroFuturaBootstrap (lwjgl3ify), which both set a CodeSource.
 */
public class Forge1710ClassSourceLookup implements ClassSourceLookup {

    /** Never reported as a class source; also flagged built-in in the mod list (hidden by default in the viewer). */
    public static final Set<String> BUILT_IN_MODS = ImmutableSet.of("mcp", "FML", "Forge", "minecraft");
    // Vanilla and Forge classes stay unattributed even when a mod jar ships patched copies of them.
    private static final String[] BUILTIN_PACKAGES = {"net.minecraft.", "net.minecraftforge.", "cpw.mods.fml."};
    private static final Pattern JAR_VERSION = Pattern.compile("[-_ +]+v?\\d.*$");

    private final Map<File, List<ModEntry>> modsBySource = new HashMap<>();
    private final String modsDir;
    private final Map<String, File> canonical = new ConcurrentHashMap<>();

    public Forge1710ClassSourceLookup() {
        this(Loader.instance().getActiveModList(), Loader.instance().getConfigDir());
    }

    Forge1710ClassSourceLookup(List<ModContainer> mods, File configDir) {
        for (ModContainer container : mods) {
            if (container.getSource() == null || BUILT_IN_MODS.contains(container.getModId())) {
                continue;
            }
            File source = canonical(container.getSource());
            this.modsBySource.computeIfAbsent(source, k -> new ArrayList<>()).add(new ModEntry(container));
        }
        this.modsDir = configDir == null ? null : canonical(new File(configDir.getParentFile(), "mods")).getPath() + File.separator;
    }

    @Override
    public String identify(Class<?> clazz) throws Exception {
        String name = clazz.getName();
        for (String prefix : BUILTIN_PACKAGES) {
            if (name.startsWith(prefix)) {
                return null;
            }
        }
        File source = sourceOf(clazz);
        if (source == null) {
            return null;
        }
        List<ModEntry> mods = this.modsBySource.get(source);
        if (mods != null) {
            return pick(mods, name);
        }
        // Coremods and libraries without a mod container, if they sit in the mods folder.
        if (this.modsDir != null && source.isFile() && source.getPath().startsWith(this.modsDir)) {
            String fileName = source.getName();
            if (fileName.endsWith(".jar")) {
                fileName = fileName.substring(0, fileName.length() - 4);
            }
            String stripped = JAR_VERSION.matcher(fileName).replaceFirst("");
            return stripped.isEmpty() ? fileName : stripped;
        }
        return null;
    }

    /** One jar can hold several mods (GT5-Unofficial): pick the one whose main class package fits best. */
    private static String pick(List<ModEntry> mods, String className) {
        if (mods.size() == 1) {
            return mods.get(0).id;
        }
        String[] segments = packageOf(className).split("\\.");
        ModEntry best = mods.get(0);
        int bestScore = -1;
        for (ModEntry mod : mods) {
            int score = 0;
            while (score < segments.length && score < mod.packageSegments.length
                    && segments[score].equals(mod.packageSegments[score])) {
                score++;
            }
            if (score > bestScore) {
                best = mod;
                bestScore = score;
            }
        }
        return best.id;
    }

    private File sourceOf(Class<?> clazz) throws MalformedURLException {
        ProtectionDomain domain = clazz.getProtectionDomain();
        CodeSource codeSource = domain == null ? null : domain.getCodeSource();
        URL url = codeSource == null ? null : codeSource.getLocation();
        if (url == null) {
            return null;
        }
        if (url.getProtocol().equals("jar")) {
            String inner = url.getFile();
            int bang = inner.indexOf("!/");
            url = new URL(bang >= 0 ? inner.substring(0, bang) : inner);
        }
        if (!url.getProtocol().equals("file")) {
            return null;
        }
        File file = toFile(url);
        // LaunchWrapper gives the .class file itself for classes loaded from a folder: walk up to the folder root.
        if (file.getName().endsWith(".class")) {
            int depth = clazz.getName().split("\\.").length;
            for (int i = 0; i < depth && file != null; i++) {
                file = file.getParentFile();
            }
            if (file == null) {
                return null;
            }
        }
        return canonical(file);
    }

    private static File toFile(URL url) {
        try {
            return new File(url.toURI());
        } catch (URISyntaxException | IllegalArgumentException e) {
            try {
                return new File(URLDecoder.decode(url.getPath(), "UTF-8"));
            } catch (UnsupportedEncodingException ex) {
                return new File(url.getPath());
            }
        }
    }

    private File canonical(File file) {
        return this.canonical.computeIfAbsent(file.getPath(), path -> {
            try {
                return file.getCanonicalFile();
            } catch (IOException e) {
                return file.getAbsoluteFile();
            }
        });
    }

    private static String packageOf(String className) {
        int dot = className.lastIndexOf('.');
        return dot < 0 ? "" : className.substring(0, dot);
    }

    private static final class ModEntry {
        final String id;
        final String[] packageSegments;

        ModEntry(ModContainer container) {
            this.id = container.getModId();
            Object mod = container.getMod();
            Class<?> anchor;
            if (mod != null) {
                anchor = mod.getClass();
            } else if (container instanceof InjectedModContainer) {
                anchor = ((InjectedModContainer) container).wrappedContainer.getClass();
            } else {
                anchor = container.getClass();
            }
            String pkg = packageOf(anchor.getName());
            this.packageSegments = pkg.isEmpty() ? new String[0] : pkg.split("\\.");
        }
    }
}
