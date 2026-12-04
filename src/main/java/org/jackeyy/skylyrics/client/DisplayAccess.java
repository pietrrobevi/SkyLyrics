package org.jackeyy.skylyrics.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.world.entity.Display;
import org.joml.Quaternionfc;
import org.joml.Vector3fc;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Finds the private synched-data keys of Display / TextDisplay by their TYPE and id order, never by name:
 * at runtime Minecraft uses intermediary names, so name-based reflection fails in production.
 *
 * Display declares (in id order): INT start-delta, INT duration, INT pos/rot duration, VECTOR3 translation,
 * VECTOR3 scale, QUATERNION left rotation, QUATERNION right rotation, BYTE billboard, INT brightness,
 * FLOAT view range, FLOAT shadow radius, FLOAT shadow strength, FLOAT width, FLOAT height, INT glow colour.
 * TextDisplay: COMPONENT text, INT line width, INT background, BYTE opacity, BYTE flags.
 */
public final class DisplayAccess {
    public final EntityDataAccessor<Integer> interpStart, interpDuration, posRotDuration, brightness, glowColor;
    public final EntityDataAccessor<Vector3fc> translation, scale;
    public final EntityDataAccessor<Quaternionfc> leftRotation, rightRotation;
    public final EntityDataAccessor<Byte> billboard;
    public final EntityDataAccessor<Float> viewRange;
    public final EntityDataAccessor<Component> text;
    public final EntityDataAccessor<Integer> lineWidth, background;
    public final EntityDataAccessor<Byte> textOpacity, styleFlags;

    private static DisplayAccess instance;
    private static String failure;

    public static synchronized DisplayAccess get() {
        if (instance == null && failure == null) {
            try { instance = new DisplayAccess(); }
            catch (Throwable t) { failure = t.getClass().getSimpleName() + ": " + t.getMessage(); throw new IllegalStateException(failure, t); }
        }
        if (instance == null) throw new IllegalStateException(failure);
        return instance;
    }

    @SuppressWarnings("unchecked")
    private DisplayAccess() throws Exception {
        List<EntityDataAccessor<?>> d = accessors(Display.class);
        List<EntityDataAccessor<?>> t = accessors(Display.TextDisplay.class);
        List<EntityDataAccessor<?>> ints = of(d, EntityDataSerializers.INT);
        List<EntityDataAccessor<?>> vecs = of(d, EntityDataSerializers.VECTOR3);
        List<EntityDataAccessor<?>> quats = of(d, EntityDataSerializers.QUATERNION);
        List<EntityDataAccessor<?>> bytes = of(d, EntityDataSerializers.BYTE);
        List<EntityDataAccessor<?>> floats = of(d, EntityDataSerializers.FLOAT);
        need(ints, 5, "Display INT");
        need(vecs, 2, "Display VECTOR3");
        need(quats, 2, "Display QUATERNION");
        need(bytes, 1, "Display BYTE");
        need(floats, 5, "Display FLOAT");
        interpStart = (EntityDataAccessor<Integer>) ints.get(0);
        interpDuration = (EntityDataAccessor<Integer>) ints.get(1);
        posRotDuration = (EntityDataAccessor<Integer>) ints.get(2);
        brightness = (EntityDataAccessor<Integer>) ints.get(3);
        glowColor = (EntityDataAccessor<Integer>) ints.get(4);
        translation = (EntityDataAccessor<Vector3fc>) vecs.get(0);
        scale = (EntityDataAccessor<Vector3fc>) vecs.get(1);
        leftRotation = (EntityDataAccessor<Quaternionfc>) quats.get(0);
        rightRotation = (EntityDataAccessor<Quaternionfc>) quats.get(1);
        billboard = (EntityDataAccessor<Byte>) bytes.get(0);
        viewRange = (EntityDataAccessor<Float>) floats.get(0);

        List<EntityDataAccessor<?>> comps = of(t, EntityDataSerializers.COMPONENT);
        List<EntityDataAccessor<?>> tints = of(t, EntityDataSerializers.INT);
        List<EntityDataAccessor<?>> tbytes = of(t, EntityDataSerializers.BYTE);
        need(comps, 1, "TextDisplay COMPONENT");
        need(tints, 2, "TextDisplay INT");
        need(tbytes, 2, "TextDisplay BYTE");
        text = (EntityDataAccessor<Component>) comps.get(0);
        lineWidth = (EntityDataAccessor<Integer>) tints.get(0);
        background = (EntityDataAccessor<Integer>) tints.get(1);
        textOpacity = (EntityDataAccessor<Byte>) tbytes.get(0);
        styleFlags = (EntityDataAccessor<Byte>) tbytes.get(1);
    }

    private static List<EntityDataAccessor<?>> accessors(Class<?> c) throws IllegalAccessException {
        List<EntityDataAccessor<?>> out = new ArrayList<>();
        for (Field f : c.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || !EntityDataAccessor.class.isAssignableFrom(f.getType())) continue;
            f.setAccessible(true);
            Object v = f.get(null);
            if (v instanceof EntityDataAccessor<?> a) out.add(a);
        }
        out.sort(Comparator.comparingInt(EntityDataAccessor::id));
        return out;
    }

    private static List<EntityDataAccessor<?>> of(List<EntityDataAccessor<?>> all, EntityDataSerializer<?> s) {
        List<EntityDataAccessor<?>> out = new ArrayList<>();
        for (EntityDataAccessor<?> a : all) if (a.serializer() == s) out.add(a);
        return out;
    }

    private static void need(List<?> l, int n, String what) {
        if (l.size() < n) throw new IllegalStateException("Expected " + n + " " + what + " data keys, found " + l.size() + " (game version changed?)");
    }
}
