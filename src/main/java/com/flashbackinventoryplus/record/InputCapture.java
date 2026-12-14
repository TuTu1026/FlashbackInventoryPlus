package com.flashbackinventoryplus.record;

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

    /**
     * Labels for keys GLFW has no printable name for, i.e. exactly the keys that used to fall through
     * to {@code InputConstants.getDisplayName()} and come out localised (e.g. a localised "Left Shift").
     * Deliberately ASCII so the overlay reads the same on every client language.
     */
    private static final Map<Integer, String> FIXED_LABELS = Map.ofEntries(
            Map.entry(GLFW.GLFW_KEY_SPACE, "SPACE"),
            Map.entry(GLFW.GLFW_KEY_TAB, "Tab"),
            Map.entry(GLFW.GLFW_KEY_ENTER, "Enter"),
            Map.entry(GLFW.GLFW_KEY_KP_ENTER, "Enter"),
            Map.entry(GLFW.GLFW_KEY_BACKSPACE, "Backspace"),
            Map.entry(GLFW.GLFW_KEY_DELETE, "Delete"),
            Map.entry(GLFW.GLFW_KEY_INSERT, "Insert"),
            Map.entry(GLFW.GLFW_KEY_ESCAPE, "Esc"),
            Map.entry(GLFW.GLFW_KEY_CAPS_LOCK, "Caps"),
            Map.entry(GLFW.GLFW_KEY_HOME, "Home"),
            Map.entry(GLFW.GLFW_KEY_END, "End"),
            Map.entry(GLFW.GLFW_KEY_PAGE_UP, "PageUp"),
            Map.entry(GLFW.GLFW_KEY_PAGE_DOWN, "PageDown"),
            Map.entry(GLFW.GLFW_KEY_UP, "Up"),
            Map.entry(GLFW.GLFW_KEY_DOWN, "Down"),
            Map.entry(GLFW.GLFW_KEY_LEFT, "Left"),
            Map.entry(GLFW.GLFW_KEY_RIGHT, "Right"),
            Map.entry(GLFW.GLFW_KEY_LEFT_SHIFT, "LShift"),
            Map.entry(GLFW.GLFW_KEY_RIGHT_SHIFT, "RShift"),
            Map.entry(GLFW.GLFW_KEY_LEFT_CONTROL, "LCtrl"),
            Map.entry(GLFW.GLFW_KEY_RIGHT_CONTROL, "RCtrl"),
            Map.entry(GLFW.GLFW_KEY_LEFT_ALT, "LAlt"),
            Map.entry(GLFW.GLFW_KEY_RIGHT_ALT, "RAlt"),
            Map.entry(GLFW.GLFW_KEY_LEFT_SUPER, "LWin"),
            Map.entry(GLFW.GLFW_KEY_RIGHT_SUPER, "RWin"),
            // F1 - F12: GLFW has no printable name for these, so they otherwise fall back to Key294...
            Map.entry(GLFW.GLFW_KEY_F1, "F1"),
            Map.entry(GLFW.GLFW_KEY_F2, "F2"),
            Map.entry(GLFW.GLFW_KEY_F3, "F3"),
            Map.entry(GLFW.GLFW_KEY_F4, "F4"),
            Map.entry(GLFW.GLFW_KEY_F5, "F5"),
            Map.entry(GLFW.GLFW_KEY_F6, "F6"),
            Map.entry(GLFW.GLFW_KEY_F7, "F7"),
            Map.entry(GLFW.GLFW_KEY_F8, "F8"),
            Map.entry(GLFW.GLFW_KEY_F9, "F9"),
            Map.entry(GLFW.GLFW_KEY_F10, "F10"),
            Map.entry(GLFW.GLFW_KEY_F11, "F11"),
            Map.entry(GLFW.GLFW_KEY_F12, "F12"),
            Map.entry(GLFW.GLFW_KEY_PRINT_SCREEN, "PrtSc"),
            Map.entry(GLFW.GLFW_KEY_SCROLL_LOCK, "ScrollLock"),
            Map.entry(GLFW.GLFW_KEY_PAUSE, "Pause"),
            Map.entry(GLFW.GLFW_KEY_MENU, "Menu"),
            // Numpad
            Map.entry(GLFW.GLFW_KEY_KP_0, "Num0"),
            Map.entry(GLFW.GLFW_KEY_KP_1, "Num1"),
            Map.entry(GLFW.GLFW_KEY_KP_2, "Num2"),
            Map.entry(GLFW.GLFW_KEY_KP_3, "Num3"),
            Map.entry(GLFW.GLFW_KEY_KP_4, "Num4"),
            Map.entry(GLFW.GLFW_KEY_KP_5, "Num5"),
            Map.entry(GLFW.GLFW_KEY_KP_6, "Num6"),
            Map.entry(GLFW.GLFW_KEY_KP_7, "Num7"),
            Map.entry(GLFW.GLFW_KEY_KP_8, "Num8"),
            Map.entry(GLFW.GLFW_KEY_KP_9, "Num9"),
            Map.entry(GLFW.GLFW_KEY_KP_DECIMAL, "NumDel"),
            Map.entry(GLFW.GLFW_KEY_KP_DIVIDE, "Num/"),
            Map.entry(GLFW.GLFW_KEY_KP_MULTIPLY, "Num*"),
            Map.entry(GLFW.GLFW_KEY_KP_SUBTRACT, "Num-"),
            Map.entry(GLFW.GLFW_KEY_KP_ADD, "Num+"));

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
        String fixed = FIXED_LABELS.get(keyCode);
        if (fixed != null) {
            return fixed;
        }
        return LABELS.computeIfAbsent(keyCode, code -> {
            String name = GLFW.glfwGetKeyName(code, 0);
            if (name != null && !name.isBlank()) {
                return name.length() == 1 ? name.toUpperCase() : Character.toUpperCase(name.charAt(0)) + name.substring(1);
            }
            return "Key" + code;
        });
    }
}
