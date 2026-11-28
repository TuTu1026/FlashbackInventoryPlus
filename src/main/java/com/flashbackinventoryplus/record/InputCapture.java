package com.flashbackinventoryplus.record;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Full-keyboard + mouse-button capture, reusing the "held keys" model from Flashback-Inventory. */
public final class InputCapture {

    private static final Map<Integer, String> LABELS = new ConcurrentHashMap<>();
    private static volatile long lastWheelMillis;
    private static volatile int lastWheelDirection;

    private InputCapture() {
    }

    public static List<String> keysDown() {
        Minecraft minecraft = Minecraft.getInstance();
        long window = minecraft.getWindow().getWindow();
        LinkedHashSet<String> down = new LinkedHashSet<>();
        if (minecraft.options.keyAttack.isDown()) {
            down.add("Mouse1");
        }
        if (minecraft.options.keyUse.isDown()) {
            down.add("Mouse2");
        }
        if (minecraft.options.keyPickItem.isDown()) {
            down.add("Mouse3");
        }
        for (int key = GLFW.GLFW_KEY_SPACE; key <= GLFW.GLFW_KEY_LAST; key++) {
            if (key == GLFW.GLFW_KEY_UNKNOWN) {
                continue;
            }
            if (GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS) {
                down.add(label(key));
            }
        }
        if (lastWheelDirection != 0 && System.currentTimeMillis() - lastWheelMillis < 300) {
            down.add(lastWheelDirection > 0 ? "WheelUp" : "WheelDown");
        }
        return new ArrayList<>(down);
    }

    public static void onMouseWheel(double delta) {
        lastWheelDirection = delta > 0 ? 1 : delta < 0 ? -1 : 0;
        lastWheelMillis = System.currentTimeMillis();
    }

    private static String label(int keyCode) {
        if (keyCode == GLFW.GLFW_KEY_SPACE) {
            return "SPACE";
        }
        return LABELS.computeIfAbsent(keyCode, code -> {
            String name = GLFW.glfwGetKeyName(code, 0);
            if (name != null && !name.isBlank()) {
                return name.length() == 1 ? name.toUpperCase() : Character.toUpperCase(name.charAt(0)) + name.substring(1);
            }
            try {
                return InputConstants.Type.KEYSYM.getOrCreate(code).getDisplayName().getString()
                        .toUpperCase(java.util.Locale.ROOT);
            } catch (Throwable ignored) {
                return "Key" + code;
            }
        });
    }
}
