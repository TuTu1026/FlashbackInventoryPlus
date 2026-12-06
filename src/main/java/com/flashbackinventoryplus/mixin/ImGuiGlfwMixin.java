package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.InputLock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cuts Flashback's editor UI off from the real input devices while the replay GUI is taken over.
 *
 * <p>Flashback's ImGui backend is a copy of imgui-java's GLFW implementation
 * ({@code com.moulberry.flashback.editor.ui.CustomImGuiImplGlfw}). Every key press, mouse button,
 * wheel tick and cursor move reaches ImGui through these five public callback methods - cancelling
 * them at the head means the editor never sees the event at all, no matter what the Minecraft level
 * handlers do.</p>
 *
 * <p>Why not the ImGuiIO flag route ({@code NoMouse} / {@code NoMouseCursorChange})? Because
 * {@code ImGui.getIO()} is a native call that hard-aborts the process when no ImGui context is
 * current - that is what killed the game twice on 2026-11-29. This hook never touches a native
 * pointer: pure Java, cannot crash.</p>
 */
@Mixin(targets = "com.moulberry.flashback.editor.ui.CustomImGuiImplGlfw", remap = false)
public abstract class ImGuiGlfwMixin {

    @Inject(method = "keyCallback", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void fip$blockKey(long window, int key, int scancode, int action, int mods, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "charCallback", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void fip$blockChar(long window, int codepoint, int mods, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "mouseButtonCallback", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void fip$blockMouseButton(long window, int button, int action, int mods, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "scrollCallback", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void fip$blockScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }

    @Inject(method = "cursorPosCallback", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
    private void fip$blockCursorPos(long window, double xPos, double yPos, CallbackInfo ci) {
        if (InputLock.isLocked()) {
            ci.cancel();
        }
    }
}
