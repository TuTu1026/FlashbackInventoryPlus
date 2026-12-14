package com.flashbackinventoryplus.mixin;

import net.minecraft.client.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * The two setters {@code Camera} keeps protected. Both recompute the derived state on their own
 * ({@code setRotation} rebuilds the rotation quaternion and the forwards/up/left vectors), so calling
 * them is enough to move the camera exactly - no manual matrix math on our side.
 */
@Mixin(Camera.class)
public interface CameraInvoker {

    /** {@code setRotation(yRot, xRot)} - yaw first, pitch second. */
    @Invoker("setRotation")
    void flashbackinventoryplus$setRotation(float yRot, float xRot);

    @Invoker("setPosition")
    void flashbackinventoryplus$setPosition(double x, double y, double z);
}