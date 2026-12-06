package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Paints the replay's paper doll on the vanilla doll's own layer.
 *
 * <p>{@code InventoryScreen.renderBg} draws the background texture and then, at the very end, the
 * doll. Everything else - slot items, labels, the carried stack and the hovered item's tooltip
 * (drawn at the end of {@code InventoryScreen.render}) - comes after {@code renderBg}. Repainting
 * the doll after {@code render()} instead put it on top of the tooltips and hid their text.</p>
 *
 * <p>Injecting at the tail of {@code renderBg} keeps exactly the vanilla stack order, and the
 * background is already laid down, so the black silhouette the replay's skinless viewer draws is
 * covered at the same coordinate and pose it was drawn with.</p>
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenDollMixin {

    @Inject(method = "renderBg", at = @At("TAIL"), require = 0)
    private void flashbackinventoryplus$afterBackground(GuiGraphics graphics, float partialTick,
                                                       int mouseX, int mouseY, CallbackInfo ci) {
        ReplayGuiController.paintRecordedDoll(graphics,
                (InventoryScreen) (Object) this, mouseX, mouseY);
    }
}
