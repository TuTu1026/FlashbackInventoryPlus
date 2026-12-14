package com.flashbackinventoryplus.mixin.iris;

import com.flashbackinventoryplus.compat.IrisHandCompat;
import net.minecraft.world.InteractionHand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Re-opens Iris' first-person hand pass while a Flashback replay is being watched.
 *
 * <p>Iris 1.8.x renders hands inside its own pipeline and refuses to when
 * {@code gameMode.getPlayerMode()} is {@code SPECTATOR}. A replay viewer is always a spectator, so
 * with a shaderpack enabled Iris draws no hand at all while the vanilla (no-shader) path does -
 * Flashback patches that single game-mode check, but only inside {@code GameRenderer}, which Iris
 * never calls.</p>
 *
 * <p>{@code @Pseudo}: Iris is optional at runtime (it is only in {@code suggests}, never a hard
 * dependency), so the mixin must be skipped silently when the pack's class is absent.</p>
 *
 * <p>{@code remap = false}: the target is another mod's already-intermediary class, so no mapping
 * may be applied to the target name or its method names.</p>
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pathways.HandRenderer", remap = false)
public abstract class IrisHandRendererMixin {

    @Inject(method = "canRender", at = @At("RETURN"), cancellable = true, remap = false)
    private void flashbackinventoryplus$allowReplayHand(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            return;
        }
        if (IrisHandCompat.allowReplayHand()) {
            cir.setReturnValue(true);
        }
    }

    /**
     * Iris picks the translucent arm by reading {@code Minecraft.player}'s held item. In a replay that
     * is the viewer, so a recorded glass/ice block in hand would land in the solid pass. Optional:
     * {@code require = 0} keeps a missing/renamed method from taking the hand gate above with it.
     */
    @Inject(method = "isHandTranslucent", at = @At("HEAD"), cancellable = true, remap = false,
            require = 0)
    private void flashbackinventoryplus$spectatedTranslucency(InteractionHand hand,
                                                              CallbackInfoReturnable<Boolean> cir) {
        Boolean spectated = IrisHandCompat.spectatedHandTranslucent(hand);
        if (spectated != null) {
            cir.setReturnValue(spectated);
        }
    }
}