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

package me.lucko.spark.common.platform.world;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongConsumer;

/**
 * GTNH: the unload queue of Bukkit hybrids (Thermos, Crucible: CraftBukkit's {@code LongHashSet}, not a {@code Set}).
 * sparkNH can't be built against it, so a subclass is made at runtime: its {@code add(int x, int z)}, which the chunk
 * provider queues chunks with, tells a listener of each chunk newly queued. It names only JDK types, so it loads beside
 * the queue's class.
 */
public final class BukkitUnloadQueue {
    static final String LONG_HASH_SET = "org.bukkit.craftbukkit.util.LongHashSet";
    private static final String LISTENER = "sparkListener";
    private static final Map<Class<?>, Class<?>> SUBCLASSES = new ConcurrentHashMap<>();

    private BukkitUnloadQueue() {
    }

    /**
     * A copy of the queue that tells the listener, or null for a queue of another kind or one already wrapped.
     *
     * @param listener told the chunk key ({@code ChunkCoordIntPair.chunkXZ2Int}) of each chunk added
     */
    public static Object wrap(Object queue, LongConsumer listener) throws ReflectiveOperationException {
        return queue.getClass().getName().equals(LONG_HASH_SET) ? copy(queue, listener) : null;
    }

    static Object copy(Object queue, LongConsumer listener) throws ReflectiveOperationException {
        Class<?> type = queue.getClass();
        Class<?> subclass = SUBCLASSES.get(type);
        if (subclass == null) {
            subclass = define(type);
            SUBCLASSES.put(type, subclass);
        }
        Object out = subclass.getConstructor().newInstance();
        Method add = type.getMethod("add", long.class);
        for (long key : (long[]) type.getMethod("toArray").invoke(queue)) {
            add.invoke(out, key); // add(long): not watched
        }
        Field field = subclass.getField(LISTENER);
        field.set(out, listener);
        return out;
    }

    private static Class<?> define(Class<?> type) {
        String name = "me/lucko/spark/generated/" + type.getSimpleName() + "Watched";
        String parent = Type.getInternalName(type);
        String consumer = Type.getInternalName(LongConsumer.class);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V1_6, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, parent, null); // no frames needed
        cw.visitField(Opcodes.ACC_PUBLIC, LISTENER, "L" + consumer + ";", null, null).visitEnd();

        MethodVisitor init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, parent, "<init>", "()V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();

        // boolean add(int x, int z) { boolean added = super.add(x, z); if (added && listener != null)
        //     listener.accept(x & 0xFFFFFFFFL | (long) z << 32); return added; }
        MethodVisitor add = cw.visitMethod(Opcodes.ACC_PUBLIC, "add", "(II)Z", null, null);
        add.visitCode();
        add.visitVarInsn(Opcodes.ALOAD, 0);
        add.visitVarInsn(Opcodes.ILOAD, 1);
        add.visitVarInsn(Opcodes.ILOAD, 2);
        add.visitMethodInsn(Opcodes.INVOKESPECIAL, parent, "add", "(II)Z", false);
        add.visitVarInsn(Opcodes.ISTORE, 3);
        Label done = new Label();
        add.visitVarInsn(Opcodes.ILOAD, 3);
        add.visitJumpInsn(Opcodes.IFEQ, done);
        add.visitVarInsn(Opcodes.ALOAD, 0);
        add.visitFieldInsn(Opcodes.GETFIELD, name, LISTENER, "L" + consumer + ";");
        add.visitVarInsn(Opcodes.ASTORE, 4);
        add.visitVarInsn(Opcodes.ALOAD, 4);
        add.visitJumpInsn(Opcodes.IFNULL, done);
        add.visitVarInsn(Opcodes.ALOAD, 4);
        add.visitVarInsn(Opcodes.ILOAD, 1);
        add.visitInsn(Opcodes.I2L);
        add.visitLdcInsn(0xFFFFFFFFL);
        add.visitInsn(Opcodes.LAND);
        add.visitVarInsn(Opcodes.ILOAD, 2);
        add.visitInsn(Opcodes.I2L);
        add.visitIntInsn(Opcodes.BIPUSH, 32);
        add.visitInsn(Opcodes.LSHL);
        add.visitInsn(Opcodes.LOR);
        add.visitMethodInsn(Opcodes.INVOKEINTERFACE, consumer, "accept", "(J)V", true);
        add.visitLabel(done);
        add.visitVarInsn(Opcodes.ILOAD, 3);
        add.visitInsn(Opcodes.IRETURN);
        add.visitMaxs(0, 0);
        add.visitEnd();
        cw.visitEnd();

        byte[] bytes = cw.toByteArray();
        return new ClassLoader(type.getClassLoader()) {
            Class<?> define() {
                return defineClass(name.replace('/', '.'), bytes, 0, bytes.length);
            }
        }.define();
    }
}
