package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.replay.InputLock;
import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Swallows every key while the replay takeover is active, except two:
 * the toggle key itself (the only way out) and the play/pause key (pausing a replay is a read-only
 * action - it never touches the recorded inventory, and a viewer wants to stop on a frame and look).
 */
@Mixin(KeyboardHandler.class)
public class KeyboardMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$keyPress(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (!InputLock.isLocked()) {
            return;
        }
        if (FlashbackInventoryPlus.syntheticKey()) {
            // we inject an F1 ourselves to hide Flashback's editor UI on toggle
            return;
        }
        if (FlashbackInventoryPlus.toggleKeyMatches(key, scancode)) {
            return;
        }
        if (FlashbackInventoryPlus.isPlayPauseKey(key, scancode)) {
            return;
        }
        if (key == org.lwjgl.glfw.GLFW.GLFW_KEY_F1) {
            // F1 is "show/hide the editor UI": the viewer must always be able to bring the panels
            // back, otherwise a full-screen takeover hides the only way to see what is being shown.
            return;
        }
        // Forward the press to the rebuilt screen (book page arrows, container navigation...).
        // The rebuilt screen is never set on minecraft.screen, so vanilla's own dispatch would
        // never reach it; without this the replayed book stays stuck on the recorded first page.
        net.minecraft.client.gui.screens.Screen rebuilt = ReplayGuiController.replayScreen();
        if (rebuilt != null && ReplayGuiController.isForwardingInput()) {
            try {
                rebuilt.keyPressed(key, scancode, modifiers);
            } catch (Throwable ignored) {
                // a rebuilt screen that rejects a key must not break the lock
            }
        }
        ci.cancel();
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true, require = 0)
    private void flashbackinventoryplus$charTyped(long window, int codepoint, int modifiers, CallbackInfo ci) {
        if (!InputLock.isLocked() || FlashbackInventoryPlus.syntheticKey()) {
            return;
        }
        // Text lives behind this method, not behind keyPress: cancelling it without forwarding left
        // every text field in a rebuilt screen (search boxes above all) permanently empty.
        net.minecraft.client.gui.screens.Screen rebuilt = ReplayGuiController.replayScreen();
        if (rebuilt != null && ReplayGuiController.isForwardingInput()) {
            try {
                rebuilt.charTyped((char) codepoint, modifiers);
            } catch (Throwable ignored) {
                // a screen that rejects a character must not break the lock
            }
        }
        ci.cancel();
    }
}
