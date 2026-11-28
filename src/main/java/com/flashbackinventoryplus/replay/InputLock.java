package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * Input takeover for the replay feature.
 *
 * <p>While {@code FIP: ON} and a replay is running, the reconstructed GUI is the real, live screen
 * built from the recording. Letting the player click or type there would mean editing a recorded
 * inventory - the damage cannot be undone afterwards. So the mod hides the real OS cursor (only the
 * recorded cursor is drawn), swallows mouse and keyboard events, and hands control back the moment
 * the feature is switched off, the replay ends, or the replay errors out.</p>
 *
 * <p>The toggle key is never swallowed: it is the only way out.</p>
 */
public final class InputLock {

    private static boolean locked;
    private static boolean warned;

    private InputLock() {
    }

    public static boolean isLocked() {
        return locked;
    }

    /** Called once per client tick; also un-locks as soon as the takeover condition disappears. */
    public static void update(Minecraft minecraft) {
        boolean shouldLock = ReplayGuiController.isTakeoverActive();
        if (shouldLock) {
            hideCursor(minecraft);
            ImGuiGuard.enforceLocked(true);
            if (!locked) {
                locked = true;
                FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] input taken over (cursor hidden, keys swallowed, ` still works)");
            }
            return;
        }
        if (locked) {
            locked = false;
            ImGuiGuard.enforceLocked(false);
            restore(minecraft);
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] input handed back");
        }
    }

    /**
     * Runs once per rendered frame. ImGui re-applies its own cursor mode every frame it draws, so a
     * single {@code glfwSetInputMode} at lock time is not enough - the OS pointer reappears as soon
     * as the editor draws. Re-asserting here (and re-flipping ImGui's NoMouse flag) is what actually
     * keeps the real pointer off screen.
     */
    public static void frameTouch(Minecraft minecraft) {
        if (!locked) {
            return;
        }
        hideCursor(minecraft);
        ImGuiGuard.enforceLocked(true);
    }

    private static void hideCursor(Minecraft minecraft) {
        try {
            if (minecraft.getWindow() != null) {
                long handle = minecraft.getWindow().getWindow();
                if (GLFW.glfwGetInputMode(handle, GLFW.GLFW_CURSOR) != GLFW.GLFW_CURSOR_HIDDEN) {
                    GLFW.glfwSetInputMode(handle, GLFW.GLFW_CURSOR, GLFW.GLFW_CURSOR_HIDDEN);
                }
            }
        } catch (Throwable ignored) {
            // the window can be gone mid-teardown
        }
    }

    /** Emergency release used when the game tears down the replay or the mod disables itself. */
    public static void forceRelease(Minecraft minecraft) {
        if (!locked) {
            return;
        }
        locked = false;
        ImGuiGuard.enforceLocked(false);
        restore(minecraft);
    }

    private static void restore(Minecraft minecraft) {
        try {
            if (minecraft.mouseHandler == null) {
                return;
            }
            if (minecraft.screen != null) {
                minecraft.mouseHandler.releaseMouse();
            } else {
                minecraft.mouseHandler.grabMouse();
            }
        } catch (Throwable t) {
            if (!warned) {
                warned = true;
                FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not restore the mouse cursor", t);
            }
        }
    }
}
