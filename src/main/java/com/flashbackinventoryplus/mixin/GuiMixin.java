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
 * Hooks the HUD pass of the replay.
 *
 * <p>The rule is "restore, do not imitate": while no recorded screen is on top, nothing is cancelled
 * and vanilla draws the hotbar, hearts, hunger, experience bar, crosshair, chat, title and action bar
 * itself - exactly the pixels a live session has. Only the frames that really need a replacement are
 * taken over: a rebuilt container screen (a screen covers the HUD in vanilla, and the rebuilt screen
 * covers the frame the same way) and the rebuilt death screen.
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
        // This frame replaced the HUD, so the chip has to be drawn here: a cancelled render never
        // reaches the TAIL injection below.
        ReplayGuiController.renderStatusBadge(graphics);
        ci.cancel();
    }

    @Inject(method = "render", at = @At("TAIL"))
    private void flashbackinventoryplus$afterRender(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        Minecraft minecraft = Minecraft.getInstance();
        // The action bar and the title are drawn here, after vanilla's own HUD and before the chip: the
        // values are pushed and cleared inside the same call, so vanilla's layers never see them twice.
        ReplayGuiController.drawRecordedText(graphics, deltaTracker);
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
