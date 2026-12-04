package org.jackeyy.skylyrics.client;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.entity.Entity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;

/**
 * Optional hooks for other client mods, found at runtime (no mixins, no compile-time dependency).
 * If a hook can't be found or fails once, it switches itself off and Sky Lyrics works as without that mod.
 *
 * <ul>
 *   <li><b>Iris</b>: with a shader pack on, lyrics are drawn as normal (not see-through) text, because shader
 *   packs draw clouds over see-through text.</li>
 *   <li><b>EntityCulling</b> hides entities that are behind blocks. Sky Lyrics' text can be "visible through
 *   terrain", so its own text displays are marked "keep visible" each frame (only ours, nothing else).</li>
 *   <li><b>Sodium</b> replaces the vanilla check "is this part of the world drawn" with its own; Sky Lyrics uses
 *   that same vanilla method, so it follows Sodium automatically. Nothing to hook.</li>
 * </ul>
 */
public final class Compat {
    private Compat() {}

    private static volatile Class<?> cullable;
    private static volatile Object irisApi;
    private static volatile MethodHandle irisShaderPackInUse;
    private static volatile MethodHandle setTimeout, setCulled;

    static {
        if (FabricLoader.getInstance().isModLoaded("entityculling")) {
            try {
                Class<?> c = Class.forName("dev.tr7zw.entityculling.access.Cullable");
                MethodHandles.Lookup l = MethodHandles.publicLookup();
                setTimeout = l.findVirtual(c, "setTimeout", MethodType.methodType(void.class))
                        .asType(MethodType.methodType(void.class, Object.class));
                setCulled = l.findVirtual(c, "setCulled", MethodType.methodType(void.class, boolean.class))
                        .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                cullable = c;
            } catch (Throwable t) {
                cullable = null;
            }
        }
    }

    static {
        if (FabricLoader.getInstance().isModLoaded("iris")) {
            try {
                Class<?> c = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                irisApi = c.getMethod("getInstance").invoke(null);
                irisShaderPackInUse = MethodHandles.publicLookup().findVirtual(c, "isShaderPackInUse", MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
            } catch (Throwable t) {
                irisShaderPackInUse = null;
            }
        }
    }

    /**
     * True while an Iris shader pack is switched on. Shader packs draw their sky and clouds over "see-through"
     * text (it writes no depth), which chops the lyrics up, so Sky Lyrics draws normal text then.
     */
    public static boolean shaderPackInUse() {
        MethodHandle m = irisShaderPackInUse;
        if (m == null) return false;
        try { return (boolean) m.invokeExact(irisApi); }
        catch (Throwable t) { irisShaderPackInUse = null; return false; }
    }

    /** True when the EntityCulling hook is active. */
    public static boolean entityCullingHooked() { return cullable != null; }

    /** Keep one of our own text displays from being hidden by EntityCulling's occlusion check. */
    static void keepVisible(Entity e) {
        Class<?> c = cullable;
        if (c == null || !c.isInstance(e)) return;
        try {
            setTimeout.invokeExact((Object) e);
            setCulled.invokeExact((Object) e, false);
        } catch (Throwable t) {
            cullable = null; // API changed: stop trying, the lyrics still work (they may hide behind blocks)
        }
    }

    /** Other mods found, for the sync debug overlay and the in-game test report. */
    public static List<String> knownMods() {
        List<String> out = new ArrayList<>();
        for (String id : new String[]{"sodium", "iris", "lithium", "ferritecore", "immediatelyfast", "entityculling", "moreculling",
                "dynamic_fps", "sodium-extra", "c2me", "modernfix", "krypton"}) {
            if (FabricLoader.getInstance().isModLoaded(id)) out.add(id);
        }
        return out;
    }
}
