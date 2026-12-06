package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces the vanilla button click sound on rebuilt replay widgets with the FIP bundled clip.
 *
 * <p>During a replay the rebuilt screen is never set on {@code minecraft.screen}, so a widget's
 * vanilla {@code playDownSound} path can either fire the wrong vanilla event alongside FIP's own
 * channel, or be swallowed when the sound manager cannot be reached from the rebuilt widget. While
 * input is being forwarded to the rebuilt screen we cancel the vanilla sound and play the single
 * consistent FIP click clip instead.</p>
 */
@Mixin(AbstractWidget.class)
public abstract class AbstractWidgetMixin {

    @Inject(method = "playDownSound", at = @At("HEAD"), cancellable = true)
    private void flashbackinventoryplus$replayClick(SoundManager soundManager, CallbackInfo ci) {
        if (ReplayGuiController.isForwardingInput()) {
            ReplayGuiController.playReplayClick();
            ci.cancel();
        }
    }
}
