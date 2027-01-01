package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.ClickTrace;
import com.flashbackinventoryplus.record.InputCapture;
import com.flashbackinventoryplus.replay.InputLock;
import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mouse side of the takeover: clicks, wheel and raw movement are dropped while it is active.
 * Scroll is still forwarded to the recorder when we are not locked (WheelUp / WheelDown chips).
 *
 * <p>While locked, clicks and movement are forwarded to the rebuilt screen (book arrows, menu
 * buttons) instead of being dropped outright: the rebuilt screen is never set on
 * {@code minecraft.screen}, so vanilla's own dispatch would never reach it. Coordinates are raw
 * window pixels and have to be divided by the GUI scale before being handed to the widgets.</p>
 */
@Mixin(MouseHandler.class)
public class MouseMixin {

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$onPress(long window, int button, int action, int modifiers, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            Screen rebuilt = ReplayGuiController.replayScreen();
            if (rebuilt != null && ReplayGuiController.isForwardingInput()) {
                Minecraft mc = Minecraft.getInstance();
                double[] gui = scaledMouse(mc);
                try {
                    if (action == 1) {
                        rebuilt.mouseClicked(gui[0], gui[1], button);
                    } else if (action == 0) {
                        rebuilt.mouseReleased(gui[0], gui[1], button);
                    }
                } catch (Throwable ignored) {
                    // a rebuilt screen that rejects the click must not break the lock
                }
            }
            ci.cancel();
            return;
        }
        // Recording: a click is the only trace a screen built from live client data leaves behind.
        // It is taken here, at the raw input, because Screen does not implement mouseClicked itself -
        // each screen and each widget list does it in its own way, and some never call a screen method
        // at all. The raw press is the one point every click passes through.
        if (action == 1) {
            Minecraft mc = Minecraft.getInstance();
            if (mc.screen != null) {
                double[] gui = scaledMouse(mc);
                ClickTrace.note(mc.screen.getClass().getName(), gui[0], gui[1], button);
            }
        }
    }

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$onMove(long window, double x, double y, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            Screen rebuilt = ReplayGuiController.replayScreen();
            if (rebuilt != null && ReplayGuiController.isForwardingInput()) {
                Minecraft mc = Minecraft.getInstance();
                double[] gui = scaledMouse(mc);
                try {
                    rebuilt.mouseMoved(gui[0], gui[1]);
                } catch (Throwable ignored) {
                    // ignore
                }
            }
            ci.cancel();
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$onScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
            return;
        }
        InputCapture.onMouseWheel(yOffset);
    }

    /** Converts the current raw window cursor position to GUI-scaled widget coordinates. */
    private static double[] scaledMouse(Minecraft mc) {
        try {
            MouseHandler mouse = mc.mouseHandler;
            double x = mouse.xpos();
            double y = mouse.ypos();
            double scale = mc.getWindow().getGuiScale();
            if (scale > 0) {
                x /= scale;
                y /= scale;
            }
            return new double[]{x, y};
        } catch (Throwable ignored) {
            return new double[]{0, 0};
        }
    }
}
