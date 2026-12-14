package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.MouseSampler;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps the client ticking while a text editor is open <em>and we are recording</em>.
 *
 * <p>{@code BookEditScreen} and {@code AbstractSignEditScreen} inherit
 * {@code Screen.isPauseScreen() == true}, so in single player the whole game freezes the moment the
 * player starts writing. Flashback only advances its recording clock on ticks, so the entire typing
 * session collapses into a handful of frames on the same tick (or none at all): that is why the
 * replayed book flashed once and the sign's lines were never recorded, while the sign screen itself
 * still came back - the one frame written when it opened was enough to rebuild it.</p>
 *
 * <p>Returning {@code false} here lets the world keep ticking exactly like it does in multiplayer,
 * which is what makes every keystroke a frame. Gated on {@link MouseSampler#isArmed()}, i.e. only
 * while a Flashback recording is actually writable: normal gameplay is untouched, and a player who
 * is not recording still gets the vanilla pause. (Living with the world running while typing is the
 * price for a faithful replay; it only applies during recording.)</p>
 */
@Mixin(Screen.class)
public class ScreenPauseMixin {

    @Inject(method = "isPauseScreen", at = @At("HEAD"), cancellable = true, require = 0)
    private void flashbackinventoryplus$keepWorldTicking(CallbackInfoReturnable<Boolean> cir) {
        Screen self = (Screen) (Object) this;
        // A rebuilt screen was opened through Minecraft.setScreen during a replay. Vanilla pauses a
        // single-player world for pause screens, which would stop the replay clock dead, so the
        // answer is always "no" for the screen we own - exactly what multiplayer does.
        if (com.flashbackinventoryplus.replay.RealScreenHost.owns(self)) {
            cir.setReturnValue(false);
            return;
        }
        if (!MouseSampler.isArmed()) {
            return;
        }
        if (self instanceof BookEditScreen || self instanceof AbstractSignEditScreen) {
            cir.setReturnValue(false);
            return;
        }
        // A written book pauses single player exactly like the book-and-quill does, and that pause is
        // why a replayed book could never be previewed: the recording clock stood still while the
        // player flipped pages, so only page one ever reached the file and every later click had
        // nothing to replay. Multiplayer never pauses here, so this only restores that behaviour.
        if (self instanceof net.minecraft.client.gui.screens.inventory.BookViewScreen) {
            cir.setReturnValue(false);
            return;
        }
        // The death screen pauses single player too, and that would freeze the recording at the exact
        // tick we still have to write the death record for - and lose everything the player does after
        // dying. Multiplayer never pauses here, so this only restores the multiplayer behaviour.
        if (self instanceof net.minecraft.client.gui.screens.DeathScreen) {
            cir.setReturnValue(false);
        }
    }
}
