package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Keeps Flashback's own ImGui editor from reacting while the takeover is active.
 * <p>
 * Swallowing Minecraft's {@code MouseHandler} is not enough: Flashback's ImGui backend installs its
 * own GLFW callbacks, so wheel and mouse still reach the editor UI (scrolling the timeline, moving
 * sliders) even when every Minecraft key binding is blocked. ImGui has first-class switches for this
 * ({@code ImGuiConfigFlags_NoMouse}, {@code NoMouseCursorChange}, {@code NavNoCaptureKeyboard}), so we
 * flip those flags while locked and clear them again when the feature is switched off - that also
 * stops ImGui from re-showing the OS cursor behind our back.
 *
 * <p>All access is reflective: the mod must not link against ImGui (it lives inside the Flashback
 * jar), and the class may only be loaded once a replay is actually running - touching it during mod
 * init would defeat the startup fix that keeps Flashback's font atlas out of the title screen.
 */
public final class ImGuiGuard {

    private static final int NO_MOUSE = 1 << 4;          // ImGuiConfigFlags_NoMouse
    private static final int NO_MOUSE_CURSOR_CHANGE = 1 << 5;
    private static final int NAV_NO_CAPTURE_KEYBOARD = 1 << 3;
    private static final int MASK = NO_MOUSE | NO_MOUSE_CURSOR_CHANGE | NAV_NO_CAPTURE_KEYBOARD;

    private static boolean resolved;
    private static boolean available;
    private static boolean warned;

    private static Object io;
    private static Field flagsField;
    private static Method flagsGetter;
    private static Method flagsSetter;
    private static Field wheelField;
    private static Field wheelHField;

    private ImGuiGuard() {
    }

    /** Applies (or reverses) the input lock on Flashback's UI. Never throws, never blocks. */
    public static void enforceLocked(boolean locked) {
        if (!ensure()) {
            return;
        }
        try {
            int flags = readFlags();
            int updated = locked ? (flags | MASK) : (flags & ~MASK);
            writeFlags(updated);
            if (locked) {
                if (wheelField != null) {
                    wheelField.setFloat(io, 0.0f);
                }
                if (wheelHField != null) {
                    wheelHField.setFloat(io, 0.0f);
                }
            }
        } catch (Throwable t) {
            warn(t);
        }
    }

    private static int readFlags() throws Exception {
        if (flagsField != null) {
            return flagsField.getInt(io);
        }
        return (int) (Integer) flagsGetter.invoke(io);
    }

    private static void writeFlags(int value) throws Exception {
        if (flagsField != null) {
            flagsField.setInt(io, value);
            return;
        }
        flagsSetter.invoke(io, value);
    }

    private static boolean ensure() {
        if (resolved) {
            return available;
        }
        resolved = true;
        try {
            Class<?> imgui = Class.forName("imgui.ImGui");
            Object imguiIo = imgui.getMethod("getIO").invoke(null);
            if (imguiIo == null) {
                return false;
            }
            Class<?> ioClass = imguiIo.getClass();
            io = imguiIo;
            flagsField = publicField(ioClass, "ConfigFlags");
            if (flagsField == null) {
                flagsGetter = method(ioClass, "getConfigFlags");
                flagsSetter = method(ioClass, "setConfigFlags", int.class);
                if (flagsGetter == null || flagsSetter == null) {
                    return false;
                }
            }
            wheelField = publicField(ioClass, "MouseWheel");
            wheelHField = publicField(ioClass, "MouseWheelH");
            available = true;
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] ImGui input guard ready (NoMouse + NoMouseCursorChange)");
        } catch (Throwable t) {
            // No ImGui on the classpath (e.g. a replay-less session): silently do nothing.
            available = false;
        }
        return available;
    }

    private static Field publicField(Class<?> owner, String name) {
        try {
            Field f = owner.getField(name);
            if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                return null;
            }
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Method method(Class<?> owner, String name, Class<?>... args) {
        try {
            return owner.getMethod(name, args);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void warn(Throwable t) {
        if (warned) {
            return;
        }
        warned = true;
        FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] ImGui lock failed", t);
    }
}
