package com.flashbackinventoryplus.debug;

import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.replay.RealScreenHost;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Temporary diagnostic: once a second, while a recorded screen is hosted, read the state of whatever
 * animation framework is installed and put it in the log.
 *
 * <p>Every lookup is reflective and wrapped in its own try/catch, so a missing mod or a renamed class
 * simply drops that field instead of breaking the frame. Nothing here changes behaviour - it only
 * answers "which gate is closed".</p>
 */
public final class AnimationProbe {

    private static long lastLog;

    private AnimationProbe() {
    }

    public static void tick(Minecraft minecraft, Screen screen) {
        if (!PlusConfig.get().debugLog) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastLog < 1000L) {
            return;
        }
        lastLog = now;
        StringBuilder out = new StringBuilder("animation probe: screen=");
        out.append(screen.getClass().getSimpleName());
        out.append(" sameAsField=").append(minecraft.screen == screen);
        out.append(" owned=").append(RealScreenHost.owns(screen));
        append(out, "elapsedMs", call("net.weyne1.easegui.client.state.ScreenStateTracker", "getScreenElapsed", null));
        append(out, "openTime", call("net.weyne1.easegui.client.state.ScreenStateTracker", "getScreenOpenTime", null));
        append(out, "skipContainer", call("net.weyne1.easegui.client.state.ScreenStateTracker",
                "shouldSkipContainerAnimation", null));
        append(out, "resizeFrame", call("net.weyne1.easegui.client.state.ScreenStateTracker", "isResizeFrame", null));
        append(out, "frameId", call("net.weyne1.easegui.client.state.ScreenStateTracker", "getCurrentFrameId", null));
        append(out, "disabled", call("net.weyne1.easegui.client.animation.AnimationContext",
                "isAnimationDisabled", null));
        append(out, "active", call("net.weyne1.easegui.client.animation.AnimationContext", "isActive", null));
        append(out, "profile", profile());
        com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] {}", out);
    }

    private static String profile() {
        try {
            Class<?> category = Class.forName("net.weyne1.easegui.api.WidgetCategory");
            Object containers = Enum.valueOf(category.asSubclass(Enum.class), "CONTAINERS");
            Class<?> manager = Class.forName("net.weyne1.easegui.client.config.ConfigManager");
            Object profile = manager.getMethod("getProfileForCurrentContext", category).invoke(null, containers);
            if (profile == null) {
                return "null";
            }
            Object duration = profile.getClass().getMethod("getDuration").invoke(profile);
            Object enabled = profile.getClass().getMethod("isEnabled").invoke(profile);
            return "duration=" + duration + " enabled=" + enabled;
        } catch (Throwable t) {
            return "n/a";
        }
    }

    private static Object call(String className, String method, Object[] args) {
        try {
            Class<?> type = Class.forName(className);
            return type.getMethod(method).invoke(null);
        } catch (Throwable t) {
            return "n/a";
        }
    }

    private static void append(StringBuilder out, String key, Object value) {
        out.append(' ').append(key).append('=').append(value);
    }
}