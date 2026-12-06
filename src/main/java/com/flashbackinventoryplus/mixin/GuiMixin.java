package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Takes over the whole HUD pass while a recorded GUI is being replayed: vanilla hides the HUD when
 * a screen is open, so we replace {@code Gui.render} with the rebuilt screen instead of drawing the
 * hotbar underneath it. The frame is only cancelled when something was actually drawn, so a failed
 * rebuild leaves the normal HUD in place instead of blanking the hotbar.
 *
 * <p>This handler runs from the very first frame, i.e. before any client tick. It must therefore
 * only read cached state - calling into Flashback from here loads Flashback's classes too early and
 * breaks its ImGui font atlas, which crashes the game on the title screen.</p>
 */
@Mixin(Gui.class)
public class GuiMixin {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$beforeRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        // 50 Hz cursor sampling. MouseSampler holds no Flashback reference at all, so this is safe
        // on the title-screen frames that run before Flashback's classes may be touched.
        com.flashbackinventoryplus.record.MouseSampler.sample();
        if (!ReplayGuiController.render(graphics, deltaTracker)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.getCameraEntity() instanceof Player player) {
            ReplayGuiController.renderKeyOverlay(graphics, ReplayGuiController.currentTick(), player);
        }
        ci.cancel();
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void flashbackinventoryplus$afterRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        if (ReplayGuiController.isReplayLive()
                && minecraft.getCameraEntity() instanceof Player player
                && minecraft.options.getCameraType().isFirstPerson()) {
            ReplayGuiController.renderKeyOverlay(graphics, ReplayGuiController.currentTick(), player);
        }
        if (ReplayGuiController.isReplayLive()) {
            ReplayGuiController.renderStatusBadge(graphics);
        }
    }
}
