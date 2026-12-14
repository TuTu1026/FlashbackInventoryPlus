package com.flashbackinventoryplus.keyframe;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.moulberry.flashback.keyframe.change.KeyframeChange;
import com.moulberry.flashback.keyframe.handler.KeyframeHandler;
import net.minecraft.client.Minecraft;

/**
 * The change a {@link PerspectiveKeyframe} hands to Flashback's timeline.
 *
 * <p>A perspective is a discrete state, not a number: there is nothing to tween between "third
 * person" and "first person". {@link #interpolate} therefore keeps {@code this} and the value holds
 * until the next keyframe - the same behaviour as a vanilla F5 press.</p>
 *
 * <p>The camera type is applied <em>here</em>, in the frame Flashback applies the keyframe, instead
 * of only recording "someone asked for 1" for a later render pass. That is what makes the switch
 * happen on the exact tick the playhead reaches the node, in the editor and in an export alike.</p>
 */
public final class KeyframeChangePerspective implements KeyframeChange {

    public final int perspective;

    /** Keeps the "the switch is off" notice to one line per session instead of one per frame. */
    private static boolean loggedDisabled;
    /** Same, for the "nothing is spectated yet" case. */
    private static boolean loggedNoSpectator;

    public KeyframeChangePerspective(int perspective) {
        this.perspective = PerspectiveMode.clamp(perspective);
    }

    @Override
    public void apply(KeyframeHandler handler) {
        if (!com.flashbackinventoryplus.config.PlusConfig.get().perspectiveKeyframes) {
            // The export-window switch is off: this track is inert, the recorded nodes keep the camera.
            if (!loggedDisabled) {
                loggedDisabled = true;
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] perspective keyframe: track is OFF in the config "
                                + "(export window switch), recorded F5 nodes stay in charge");
            }
            PerspectiveMode.clearOverride();
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        // Before a recorded player is spectated the camera is the editor's own free flight camera.
        // Writing a camera type there fights whatever drives that camera every frame, and the view
        // ends up alternating between two positions - two worlds on top of each other.
        if (!com.flashbackinventoryplus.replay.ReplayGuiController.isExporting()
                && !com.flashbackinventoryplus.replay.ReplayGuiController.hasSpectatorPlayer(minecraft)) {
            if (!loggedNoSpectator) {
                loggedNoSpectator = true;
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] perspective keyframe: no spectator player yet, "
                                + "camera left to the editor");
            }
            PerspectiveMode.clearOverride();
            return;
        }
        PerspectiveMode.setOverride(perspective);
        PerspectiveMode.apply(minecraft, perspective);
    }

    @Override
    public KeyframeChange interpolate(KeyframeChange next, double delta) {
        return this;
    }
}