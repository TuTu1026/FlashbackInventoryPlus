package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.InputCapture;
import com.flashbackinventoryplus.replay.InputLock;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mouse side of the takeover: clicks, wheel and raw movement are dropped while it is active.
 * Scroll is still forwarded to the recorder when we are not locked (WheelUp / WheelDown chips).
 */
@Mixin(MouseHandler.class)
public class MouseMixin {

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$onPress(long window, int button, int action, int modifiers, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "onMove", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$onMove(long window, double x, double y, CallbackInfo ci) {
        if (InputLock.isLocked()) {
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
}
