package com.flashbackinventoryplus.mixin;

import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads {@code GameRenderer.renderHand}, the flag Iris (and vanilla) use to suppress the hand during
 * the spyglass zoom pass. Iris' own accessor is not on our compile classpath, and the field is
 * private, so a one-method accessor is cheaper than reflection.
 */
@Mixin(GameRenderer.class)
public interface GameRendererHandAccessor {

    @Accessor("renderHand")
    boolean flashbackinventoryplus$getRenderHand();
}