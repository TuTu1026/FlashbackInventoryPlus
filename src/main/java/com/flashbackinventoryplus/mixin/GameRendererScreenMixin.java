package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.RealScreenHost;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Keeps vanilla from drawing the rebuilt screen a second time, without touching the screen's own
 * render entry point.
 *
 * <p>Why a redirect here and not a cancel inside {@code Screen.renderWithTooltip}: that method is the
 * exact place animation mods inject their opening transform. Cancelling it at HEAD means their
 * injection never runs on the vanilla pass, and an injection that pushes a matrix would never pop it.
 * Redirecting the single call site in {@code GameRenderer.render} leaves {@code renderWithTooltip}
 * untouched - FIP calls it itself with the recorded pose, so their transform still lands, and vanilla
 * simply never gets a second copy.</p>
 */
@Mixin(GameRenderer.class)
public class GameRendererScreenMixin {

    @Redirect(
            method = "render(Lnet/minecraft/client/DeltaTracker;Z)V",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/Screen;renderWithTooltip"
                            + "(Lnet/minecraft/client/gui/GuiGraphics;IIF)V"),
            require = 0)
    private void flashbackinventoryplus$skipDuplicateRender(Screen screen, GuiGraphics graphics,
                                                            int mouseX, int mouseY, float partialTick) {
        if (RealScreenHost.owns(screen)) {
            return;
        }
        screen.renderWithTooltip(graphics, mouseX, mouseY, partialTick);
    }
}