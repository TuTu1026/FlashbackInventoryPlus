package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Makes the inventory paper doll show the recorded player instead of the viewer's stand-in.
 *
 * <p>{@code InventoryScreen.renderBg} ends with
 * {@code renderEntityInInventoryFollowsMouse(..., this.minecraft.player)}, so the doll is drawn
 * exactly once, on vanilla's own layer (slot items, labels and the hovered item's tooltip come after
 * {@code renderBg} and therefore stay above it). The redirect swaps only the entity argument.</p>
 *
 * <p>The previous version left that call alone and painted a second doll at the tail of
 * {@code renderBg}. Two overlapping models with independent head rotations looked harmless with the
 * vanilla renderer, but Entity Model Features made the second head visible - the reported "head
 * twitches left and right, only with the model mod installed". Drawing once removes the second model
 * entirely.</p>
 *
 * <p>The tail injection is kept strictly as a fallback for the case where the redirect does not fire
 * (another mod already replaced that call, or a Minecraft update moved it); it only runs when nothing
 * was drawn through the redirect, so the double model can never come back.</p>
 */
@Mixin(InventoryScreen.class)
public abstract class InventoryScreenDollMixin {

    /** Set the first time the redirect below actually replaces the vanilla doll. */
    private static boolean flashbackinventoryplus$redirectUsed;

    @Redirect(
            method = "renderBg",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/screens/inventory/InventoryScreen;"
                            + "renderEntityInInventoryFollowsMouse(Lnet/minecraft/client/gui/GuiGraphics;"
                            + "IIIIIFFF"
                            + "Lnet/minecraft/world/entity/LivingEntity;)V"),
            require = 0)
    private static void flashbackinventoryplus$recordedDoll(GuiGraphics graphics,
                                                            int x0, int y0, int x1, int y1, int size,
                                                            float yOffset, float mouseX, float mouseY,
                                                            LivingEntity entity) {
        flashbackinventoryplus$redirectUsed = true;
        LivingEntity doll = ReplayGuiController.recordedDoll(entity);
        ReplayGuiController.renderDollAt(graphics, x0, y0, x1, y1, size, yOffset, mouseX, mouseY, doll);
    }

    @Inject(method = "renderBg", at = @At("TAIL"), require = 0)
    private void flashbackinventoryplus$afterBackground(GuiGraphics graphics, float partialTick,
                                                       int mouseX, int mouseY, CallbackInfo ci) {
        if (flashbackinventoryplus$redirectUsed) {
            return;
        }
        ReplayGuiController.paintRecordedDoll(graphics,
                (InventoryScreen) (Object) this, mouseX, mouseY);
    }
}