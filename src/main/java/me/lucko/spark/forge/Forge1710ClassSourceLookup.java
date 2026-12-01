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
import me.lucko.spark.common.util.classfinder.ClassFinder;
import org.objectweb.asm.Type;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLDecoder;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Identifies the mod a class comes from by the jar (or classes folder in dev) it was loaded from.
 * Works with both LaunchWrapper and RetroFuturaBootstrap (lwjgl3ify), which both set a CodeSource.
 *
 * <p>Methods merged into a class by a mixin are attributed to the mixin's mod instead, using the
 * {@code @MixinMerged} annotation Mixin leaves on them (read reflectively: spark doesn't depend on Mixin).</p>
 */
public class Forge1710ClassSourceLookup implements ClassSourceLookup {

    /** Never reported as a class source; also flagged built-in in the mod list (hidden by default in the viewer). */
    public static final Set<String> BUILT_IN_MODS = ImmutableSet.of("mcp", "FML", "Forge", "minecraft");
    // Vanilla and Forge classes stay unattributed even when a mod jar ships patched copies of them.
    private static final String[] BUILTIN_PACKAGES = {"net.minecraft.", "net.minecraftforge.", "cpw.mods.fml."};
    private static final Pattern JAR_VERSION = Pattern.compile("[-_ +]+v?\\d.*$");
    private static final String MIXIN_MERGED = "org.spongepowered.asm.mixin.transformer.meta.MixinMerged";
    private static final String MIXIN_CLASS_INFO = "org.spongepowered.asm.mixin.transformer.ClassInfo";

    private final ClassFinder classFinder;
    private final Map<File, List<ModEntry>> modsBySource = new HashMap<>();
    private final String modsDir;
    private final Map<String, File> canonical = new ConcurrentHashMap<>();
    private final Map<String, MergedMethods> mergedMethods = new HashMap<>();
    private final Map<String, Optional<String>> mixinSources = new HashMap<>();
    /** Mixin's ClassInfo.fromCache(String), or null without Mixin (and so without merged methods) */
    private final MethodHandle mixinClassInfo = findMixinClassInfo();

    public Forge1710ClassSourceLookup(ClassFinder classFinder) {
        this(classFinder, Loader.instance().getActiveModList(), Loader.instance().getConfigDir());
    }

    Forge1710ClassSourceLookup(ClassFinder classFinder, List<ModContainer> mods, File configDir) {
        this.classFinder = classFinder;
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
        ProtectionDomain domain = clazz.getProtectionDomain();
        CodeSource codeSource = domain == null ? null : domain.getCodeSource();
        return identifySource(codeSource == null ? null : codeSource.getLocation(), name);
    }

    @Override
    public boolean supportsIdentifyingMethodCalls() {
        return this.classFinder != null && this.mixinClassInfo != null;
    }

    @Override
    public String identify(MethodCall methodCall) throws Exception {
        return identifyMerged(methodCall.getClassName(), methodCall.getMethodName(), methodCall.getMethodDescriptor());
    }

    @Override
    public String identify(MethodCallByLine methodCall) throws Exception {
        // the Java sampler only knows the line; mixin handler names are unique enough to go by name
        return identifyMerged(methodCall.getClassName(), methodCall.getMethodName(), null);
    }

    private String identifyMerged(String className, String methodName, String descriptor) throws Exception {
        if (className.equals("native") || methodName.equals("<init>") || methodName.equals("<clinit>")) {
            return null;
        }
        MergedMethods merged = this.mergedMethods.get(className);
        if (merged == null) {
            Class<?> clazz = processedByMixin(className) ? this.classFinder.findClass(className) : null;
            merged = clazz == null ? MergedMethods.NONE : MergedMethods.of(clazz);
            this.mergedMethods.put(className, merged);
        }
        String mixin = descriptor != null ? merged.byDescriptor.get(methodName + descriptor) : merged.byName.get(methodName);
        if (mixin == null) {
            return null;
        }
        Optional<String> source = this.mixinSources.get(mixin);
        if (source == null) {
            // mixin classes can't be loaded, but their .class resource tells which jar they're in
            URL url = merged.loader == null ? null : merged.loader.getResource(mixin.replace('.', '/') + ".class");
            source = Optional.ofNullable(identifySource(url, mixin));
            this.mixinSources.put(mixin, source);
        }
        return source.orElse(null);
    }

    private String identifySource(URL location, String className) throws MalformedURLException {
        File source = sourceOf(location, className);
        if (source == null) {
            return null;
        }
        List<ModEntry> mods = this.modsBySource.get(source);
        if (mods != null) {
            return pick(mods, className);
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

    /**
     * Whether Mixin has a ClassInfo for this class, which it creates for every class it applies mixins to. Only those
     * are worth reflecting on: getDeclaredMethods loads every class named in the method signatures, so doing it for
     * every profiled class (JDK ones included) loaded a lot of classes on the upload thread.
     *
     * <p>Mixin's cache is a plain HashMap filled on whichever thread loads a class, so a lookup racing a class load
     * can miss: that class then goes unattributed in this export.</p>
     */
    private boolean processedByMixin(String className) {
        try {
            return this.mixinClassInfo.invoke(className) != null;
        } catch (Throwable t) {
            return true; // can't tell: look at the class itself
        }
    }

    private static MethodHandle findMixinClassInfo() {
        try {
            // Mixin is excluded from the launch class loader's transforms, so this finds the copy Mixin itself uses
            Class<?> classInfo = Class.forName(MIXIN_CLASS_INFO, false, Forge1710ClassSourceLookup.class.getClassLoader());
            return MethodHandles.publicLookup().findStatic(classInfo, "fromCache", MethodType.methodType(classInfo, String.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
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

    /** The jar or classes folder behind a CodeSource location or a class resource URL. */
    private File sourceOf(URL url, String className) throws MalformedURLException {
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
            int depth = className.split("\\.").length;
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

    /** The mixin-merged methods of one class, by name + descriptor and by name alone when that's unambiguous. */
    private static final class MergedMethods {
        static final MergedMethods NONE = new MergedMethods(null);

        final ClassLoader loader;
        final Map<String, String> byDescriptor = new HashMap<>();
        final Map<String, String> byName = new HashMap<>();

        private MergedMethods(ClassLoader loader) {
            this.loader = loader;
        }

        static MergedMethods of(Class<?> clazz) throws ReflectiveOperationException {
            MergedMethods result = new MergedMethods(clazz.getClassLoader());
            Map<String, Set<String>> mixinsByName = new HashMap<>();
            Set<String> plainNames = new HashSet<>();
            for (Method method : clazz.getDeclaredMethods()) {
                String mixin = mixinOf(method);
                if (mixin == null) {
                    plainNames.add(method.getName());
                    continue;
                }
                result.byDescriptor.put(method.getName() + Type.getMethodDescriptor(method), mixin);
                mixinsByName.computeIfAbsent(method.getName(), k -> new HashSet<>()).add(mixin);
            }
            mixinsByName.forEach((name, mixins) -> {
                if (mixins.size() == 1 && !plainNames.contains(name)) {
                    result.byName.put(name, mixins.iterator().next());
                }
            });
            return result;
        }

        private static String mixinOf(Method method) throws ReflectiveOperationException {
            for (Annotation annotation : method.getDeclaredAnnotations()) {
                Class<? extends Annotation> type = annotation.annotationType();
                if (type.getName().equals(MIXIN_MERGED)) {
                    return (String) type.getMethod("mixin").invoke(annotation);
                }
            }
            return null;
        }
    }
}
