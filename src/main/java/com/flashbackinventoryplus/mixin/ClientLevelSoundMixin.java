package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.Recorder;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Captures the sounds the local client plays for itself.
 *
 * <p>{@code playLocalSound} is the one path that never goes through the network: hurt, death, pickup,
 * level-up and the {@code /title} chime are played by the client that owns the player, so they exist
 * in no packet and a plain replay of the packet stream is silent for all of them. Both overloads are
 * hooked because they do not call each other - the entity one builds an {@code EntityBoundSoundInstance}
 * and plays it directly.</p>
 */
@Mixin(ClientLevel.class)
public class ClientLevelSoundMixin {

    @Inject(method = "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V",
            at = @At("HEAD"))
    private void flashbackinventoryplus$localSound(double x, double y, double z, SoundEvent sound,
                                                   SoundSource source, float volume, float pitch,
                                                   boolean distanceDelay, CallbackInfo ci) {
        try {
            Recorder.onLocalSound(sound, source, volume, pitch, x, y, z);
        } catch (Throwable t) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn(
                    "[FlashbackInventory+] onLocalSound threw", t);
        }
    }

    @Inject(method = "playLocalSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/sounds/SoundEvent;"
            + "Lnet/minecraft/sounds/SoundSource;FF)V", at = @At("HEAD"))
    private void flashbackinventoryplus$localSoundOnEntity(Entity entity, SoundEvent sound,
                                                           SoundSource source, float volume, float pitch,
                                                           CallbackInfo ci) {
        if (entity == null) {
            return;
        }
        try {
            Recorder.onLocalSound(sound, source, volume, pitch, entity.getX(), entity.getY(), entity.getZ());
        } catch (Throwable t) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn(
                    "[FlashbackInventory+] onLocalSound threw", t);
        }
    }
}