package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.CameraSampler;
import com.flashbackinventoryplus.replay.ReplayGuiController;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Both ends of the shoulder camera channel, on the one method that always runs once per frame with
 * the final camera pose: {@code Camera.setup} is called after every modifier (camera mods included)
 * has had its say, so {@code TAIL} is simultaneously "the pose the frame was rendered with" and "the
 * last chance to change it before the view matrix is built".
 *
 * <p>Recording: hand the finished pose to the 60 Hz sampler (which ignores it unless the shoulder
 * perspective is really active).</p>
 *
 * <p>Replay: put the recorded pose back. This only happens when the recording actually carries a
 * shoulder trace for this tick and no Perspective keyframe owns the camera - the rule that a
 * keyframe wins over the recorded data.</p>
 */
@Mixin(Camera.class)
public abstract class CameraMixin {

    @Inject(method = "setup", at = @At("TAIL"))
    private void flashbackinventoryplus$sampleAndRestore(BlockGetter level, Entity entity, boolean detached,
                                                        boolean thirdPersonReverse, float partialTick,
                                                        CallbackInfo ci) {
        Camera camera = (Camera) (Object) this;
        CameraSampler.sample(camera);
        ReplayGuiController.applyShoulderCamera(camera, partialTick);
    }
}