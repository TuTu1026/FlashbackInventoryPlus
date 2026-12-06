package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.Recorder;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures UI button clicks while recording.
 *
 * <p>In a replay the rebuilt screens are never actually pressed, so vanilla's
 * {@code playDownSound} never fires on its own; the click the recorded player heard has to be
 * captured here and replayed through our own sound channel.</p>
 */
@Mixin(SoundManager.class)
public class SoundManagerMixin {

    @Inject(method = "play", at = @At("HEAD"))
    private void flashbackinventoryplus$play(SoundInstance sound, CallbackInfo ci) {
        try {
            Recorder.onSound(sound);
        } catch (Throwable t) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn(
                    "[FlashbackInventory+] onSound threw", t);
        }
    }
}
