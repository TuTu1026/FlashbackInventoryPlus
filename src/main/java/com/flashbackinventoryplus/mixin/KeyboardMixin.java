package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.replay.InputLock;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swallows every key while the replay takeover is active, except the toggle key itself. */
@Mixin(KeyboardHandler.class)
public class KeyboardMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$keyPress(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        if (!InputLock.isLocked()) {
            return;
        }
        if (FlashbackInventoryPlus.toggleKeyMatches(key, scancode)) {
            return;
        }        ci.cancel();
    }

    @Inject(method = "charTyped", at = @At("HEAD"), cancellable = true, require = 0)
    private void flashbackinventoryplus$charTyped(long window, int codepoint, int modifiers, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }
}
