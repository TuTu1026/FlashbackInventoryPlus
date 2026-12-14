package com.flashbackinventoryplus.mixin.export;

import com.flashbackinventoryplus.compat.ExportWindowCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the "GUI replay (FIP)" checkbox inside Flashback's export window.
 *
 * <p>Targeted by name because Flashback is a runtime-only dependency; the class is not on the
 * compile classpath. The injection point is the call to
 * {@code renderVideoOptions(EditorState, FlashbackConfigV1)} inside {@code render()} - after that
 * call the ImGui window is still open, so a widget added there belongs to it.</p>
 *
 * <p>{@code require = 0}: if a future Flashback moves that call, the checkbox silently disappears
 * instead of taking the game down.</p>
 */
@Mixin(targets = "com.moulberry.flashback.editor.ui.windows.StartExportWindow", remap = false)
public class StartExportWindowMixin {

    @Inject(method = "render",
            at = @At(value = "INVOKE",
                    shift = At.Shift.AFTER,
                    target = "Lcom/moulberry/flashback/editor/ui/windows/StartExportWindow;"
                            + "renderVideoOptions(Lcom/moulberry/flashback/state/EditorState;"
                            + "Lcom/moulberry/flashback/configuration/FlashbackConfigV1;)V"),
            require = 0,
            remap = false)
    private static void flashbackinventoryplus$drawExportToggle(CallbackInfo ci) {
        ExportWindowCompat.drawToggle();
    }
}