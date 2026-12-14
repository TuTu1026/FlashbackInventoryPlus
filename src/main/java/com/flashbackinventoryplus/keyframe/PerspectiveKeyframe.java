package com.flashbackinventoryplus.keyframe;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.keyframe.KeyframeType;
import com.moulberry.flashback.keyframe.change.KeyframeChange;
import imgui.moulberry90.ImGui;
import net.minecraft.client.Minecraft;

import java.util.Map;
import java.util.function.Consumer;

/**
 * One node on the {@code Perspective} track: the camera perspective that holds from this tick until
 * the next node.
 *
 * <p>Values: 1 = first person, 2 = third person back, 3 = third person front.</p>
 *
 * <p>There is deliberately no shoulder option. A shoulder camera is only shown where the recording
 * carries a 60 Hz camera trace for the tick - the framing depends on Shoulder Surfing's own offsets,
 * collision push-in and shoulder side, so synthesizing it from a keyframe produced a camera that
 * never existed. Legacy nodes still holding 4 degrade to 3.</p>
 *
 * <p>{@link #type} is public on purpose. Flashback's undo history serialises a keyframe through the
 * <em>concrete</em> class adapter (no {@code type} discriminator), then reads it back through
 * {@code Keyframe$TypeAdapter}, which needs that discriminator to rebuild the object. With the field
 * present both paths agree, and a project with a Perspective node loads again instead of throwing
 * "Unable to determine type of keyframe" and dropping every track in the scene.</p>
 */
public class PerspectiveKeyframe extends Keyframe {

    public final String type = "perspective";

    public int perspective;

    public PerspectiveKeyframe(int perspective) {
        this.perspective = PerspectiveMode.clamp(perspective);
    }

    @Override
    public KeyframeType<?> keyframeType() {
        return PerspectiveKeyframeType.INSTANCE;
    }

    @Override
    public Keyframe copy() {
        return new PerspectiveKeyframe(perspective);
    }

    @Override
    public KeyframeChange createChange() {
        return new KeyframeChangePerspective(perspective);
    }

    /** Discrete state: no smooth blend, the left node wins until the next one. */
    @Override
    public KeyframeChange createSmoothInterpolatedChange(Keyframe before, Keyframe from, Keyframe to,
                                                         float tick, float a, float b, float c, float d) {
        return createChange();
    }

    /** Same for hermite interpolation - a perspective has no gradient. */
    @Override
    public KeyframeChange createHermiteInterpolatedChange(Map<Float, Keyframe> keyframes, float tick) {
        return createChange();
    }

    /**
     * The editor popup shown when the node is expanded on the timeline: three radio buttons, one per
     * value. Picking one applies it to the preview immediately - the user asked for "create a node
     * and watch the view jump", not for "create a node and find out later".
     */
    @Override
    public void renderEditKeyframe(Consumer<Consumer<Keyframe>> update) {
        ImGui.text("Perspective");
        // A legacy node carrying 4 has no button of its own any more; normalize it so the popup
        // shows the value the camera is actually playing instead of "nothing selected".
        if (perspective == PerspectiveMode.SHOULDER) {
            perspective = PerspectiveMode.THIRD_PERSON_FRONT;
            update.accept(keyframe -> {
                if (keyframe instanceof PerspectiveKeyframe edited) {
                    edited.perspective = PerspectiveMode.THIRD_PERSON_FRONT;
                }
            });
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] perspective keyframe: legacy shoulder node degraded to 3 (third person front)");
        }
        String[] labels = {
                "1  First person",
                "2  Third person back",
                "3  Third person front"
        };
        for (int i = 0; i < labels.length; i++) {
            int value = i + 1;
            if (ImGui.radioButton(labels[i], perspective == value)) {
                perspective = value;
                update.accept(keyframe -> {
                    if (keyframe instanceof PerspectiveKeyframe edited) {
                        edited.perspective = value;
                    }
                });
                applyToPreview(value);
            }
        }
        ImGui.text("Shoulder view plays back from the recording only");
    }

    /** Jumps the preview to this perspective right away, without waiting for a frame to apply it. */
    static void applyToPreview(int value) {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            PerspectiveMode.setOverride(value);
            PerspectiveMode.apply(minecraft, value);
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] perspective keyframe: created {} ({})",
                    PerspectiveMode.clamp(value), PerspectiveMode.describe(value));
        } catch (Throwable ignored) {
            // the per-frame track read applies it again anyway
        }
    }
}