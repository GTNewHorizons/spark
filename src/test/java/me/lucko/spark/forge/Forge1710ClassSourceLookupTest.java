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

import com.google.gson.Gson;
import cpw.mods.fml.common.DummyModContainer;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.ModMetadata;
import me.lucko.spark.common.sampler.source.ClassSourceLookup.MethodCall;
import me.lucko.spark.common.sampler.source.ClassSourceLookup.MethodCallByLine;
import me.lucko.spark.common.util.classfinder.FallbackClassFinder;
import me.lucko.spark.test.TestClass;
import me.lucko.spark.test.TestClass2;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.spongepowered.asm.mixin.transformer.ClassInfo;
import org.spongepowered.asm.mixin.transformer.meta.MixinMerged;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class Forge1710ClassSourceLookupTest {

    private static final File GSON_JAR = sourceOf(Gson.class);
    private static final File TEST_CLASSES = sourceOf(TestClass.class);

    @Test
    public void identifiesModByJar() throws Exception {
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(null, Collections.singletonList(mod("gson", GSON_JAR, null)), null);
        assertEquals("gson", lookup.identify(Gson.class));
        assertNull(lookup.identify(TestClass.class));
    }

    @Test
    public void picksModByPackageWhenSourceIsShared() throws Exception {
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(null, Arrays.asList(
                mod("testmod", TEST_CLASSES, new TestClass()),
                mod("forgetest", TEST_CLASSES, this)
        ), null);
        assertEquals("testmod", lookup.identify(TestClass2.class));
        assertEquals("forgetest", lookup.identify(Forge1710ClassSourceLookupTest.class));
    }

    @Test
    public void ignoresBuiltInMods() throws Exception {
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(null, Collections.singletonList(mod("Forge", GSON_JAR, null)), null);
        assertNull(lookup.identify(Gson.class));
    }

    @Test
    public void namesJarsInModsFolderWithoutContainer(@TempDir Path dir) throws Exception {
        Path config = Files.createDirectories(dir.resolve("config"));
        Path jar = Files.createDirectories(dir.resolve("mods")).resolve("SomeCoremod-1.2.3.jar");
        Files.copy(GSON_JAR.toPath(), jar);

        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(null, Collections.emptyList(), config.toFile());
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, null)) {
            assertEquals("SomeCoremod", lookup.identify(loader.loadClass(Gson.class.getName())));
        }
    }

    @Test
    public void walksUpFromClassFileCodeSource() throws Exception {
        // LaunchWrapper reports the .class file itself as the CodeSource for classes loaded from a folder (dev env)
        Class<?> clazz = new ClassFileCodeSourceLoader().define(TestClass.class);
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(null, Collections.singletonList(mod("testmod", TEST_CLASSES, null)), null);
        assertEquals("testmod", lookup.identify(clazz));
    }

    @Test
    public void attributesMixinMergedMethodsToTheMixinsMod() throws Exception {
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(FallbackClassFinder.INSTANCE, Arrays.asList(
                mod("testmod", TEST_CLASSES, new TestClass()),
                mod("forgetest", TEST_CLASSES, this)
        ), null);
        String target = MixinTarget.class.getName();
        ClassInfo.markProcessed(target);

        assertTrue(lookup.supportsIdentifyingMethodCalls());
        assertEquals("forgetest", lookup.identify(MixinTarget.class));

        // async profiler: name + descriptor
        assertEquals("testmod", lookup.identify(new MethodCall(target, "handler$zza000$onTick", "(I)V")));
        assertNull(lookup.identify(new MethodCall(target, "handler$zza000$onTick", "()V")));
        assertNull(lookup.identify(new MethodCall(target, "tick", "(I)V")));
        assertEquals("testmod", lookup.identify(new MethodCall(target, "overloaded", "(J)V")));

        // Java sampler: name + line
        assertEquals("testmod", lookup.identify(new MethodCallByLine(target, "handler$zza000$onTick", 42)));
        assertNull(lookup.identify(new MethodCallByLine(target, "tick", 10)));
        // a name shared with a plain overload is ambiguous without the descriptor
        assertNull(lookup.identify(new MethodCallByLine(target, "overloaded", 10)));
    }

    @Test
    public void onlyLooksAtClassesMixinProcessed() throws Exception {
        // reflecting on a class loads the classes in its method signatures, so skip the ones Mixin never touched
        Forge1710ClassSourceLookup lookup = new Forge1710ClassSourceLookup(FallbackClassFinder.INSTANCE,
                Collections.singletonList(mod("testmod", TEST_CLASSES, new TestClass())), null);
        assertNull(lookup.identify(new MethodCall(UnprocessedTarget.class.getName(), "handler$zza000$onTick", "(I)V")));
    }

    @Test
    public void methodCallsNeedAClassFinder() {
        assertFalse(new Forge1710ClassSourceLookup(null, Collections.emptyList(), null).supportsIdentifyingMethodCalls());
    }

    @SuppressWarnings("unused")
    static class MixinTarget {
        void tick(int x) {
        }

        @MixinMerged(mixin = "me.lucko.spark.test.mixin.SomeMixin", priority = 1000)
        private void handler$zza000$onTick(int x) {
        }

        void overloaded(int x) {
        }

        @MixinMerged(mixin = "me.lucko.spark.test.mixin.SomeMixin", priority = 1000)
        void overloaded(long x) {
        }
    }

    @SuppressWarnings("unused")
    static class UnprocessedTarget {
        @MixinMerged(mixin = "me.lucko.spark.test.mixin.SomeMixin", priority = 1000)
        private void handler$zza000$onTick(int x) {
        }
    }

    private static ModContainer mod(String id, File source, Object instance) {
        ModMetadata metadata = new ModMetadata();
        metadata.modId = id;
        return new DummyModContainer(metadata) {
            @Override
            public File getSource() {
                return source;
            }

            @Override
            public Object getMod() {
                return instance;
            }
        };
    }

    private static File sourceOf(Class<?> clazz) {
        try {
            return new File(clazz.getProtectionDomain().getCodeSource().getLocation().toURI());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class ClassFileCodeSourceLoader extends ClassLoader {
        ClassFileCodeSourceLoader() {
            super(null);
        }

        Class<?> define(Class<?> original) throws Exception {
            URL url = original.getClassLoader().getResource(original.getName().replace('.', '/') + ".class");
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = url.openStream()) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) > 0; ) {
                    bytes.write(buffer, 0, n);
                }
            }
            byte[] data = bytes.toByteArray();
            ProtectionDomain domain = new ProtectionDomain(new CodeSource(url, (Certificate[]) null), null);
            return defineClass(original.getName(), data, 0, data.length, domain);
        }
    }
}
