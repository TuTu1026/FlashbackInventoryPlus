package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.compat.IrisHandCompat;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import com.mojang.blaze3d.vertex.PoseStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Draws the recorded player's hand instead of the replay viewer's.
 *
 * <p>Vanilla already renders the hand from {@code Minecraft.player}, which in a replay is the
 * invisible viewer stand-in - Flashback patches that particular call site and swaps in the player it
 * is spectating. Iris bypasses that call site (it re-issues the call from its own hand pass), so
 * every caller is intercepted here instead: inside a replay the hand belongs to the spectated
 * player, wherever the call came from.</p>
 */
@Mixin(ItemInHandRenderer.class)
public class ItemInHandRendererReplayMixin {

    @Inject(method = "renderHandsWithItems", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$renderSpectatedHands(float partialTick, PoseStack pose,
                                                            MultiBufferSource.BufferSource buffer,
                                                            LocalPlayer player, int light,
                                                            CallbackInfo ci) {
        if (IrisHandCompat.renderSpectatedHands((ItemInHandRenderer) (Object) this,
                partialTick, pose, buffer, light)) {
            ci.cancel();
        }
    }
}