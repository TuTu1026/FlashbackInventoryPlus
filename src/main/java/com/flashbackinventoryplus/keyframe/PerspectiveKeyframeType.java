package com.flashbackinventoryplus.keyframe;

import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.keyframe.KeyframeType;
import com.moulberry.flashback.keyframe.change.KeyframeChange;
import com.moulberry.flashback.keyframe.handler.KeyframeHandler;

import java.util.Map;
import java.util.TreeMap;

/**
 * The {@code Perspective} keyframe type, registered into Flashback's timeline at client start.
 *
 * <p>Why {@code hasCustomKeyframeChangeCalculation} is on: it routes every lookup through
 * {@link #customKeyframeChange}, which lets this type notice the "there is no node to the left of the
 * playhead" case and hand the camera back to the recorded F5 nodes - the user's rule that a first
 * node at tick p>0 leaves [0, p) to the recording. It also keeps the interpolation machinery out of
 * the picture, because a perspective is a stepped value.</p>
 */
public class PerspectiveKeyframeType implements KeyframeType<PerspectiveKeyframe> {

    public static final PerspectiveKeyframeType INSTANCE = new PerspectiveKeyframeType();

    private PerspectiveKeyframeType() {
    }

    @Override
    public String icon() {
        return "F5";
    }

    @Override
    public String name() {
        return "Perspective";
    }

    @Override
    public String id() {
        return "perspective";
    }

    @Override
    public Class<? extends KeyframeChange> keyframeChangeType() {
        return KeyframeChangePerspective.class;
    }

    /** New node: third person back is the neutral F5 state, and it is applied to the preview at once. */
    @Override
    public PerspectiveKeyframe createDirect() {
        PerspectiveKeyframe keyframe = new PerspectiveKeyframe(PerspectiveMode.THIRD_PERSON_BACK);
        PerspectiveKeyframe.applyToPreview(keyframe.perspective);
        return keyframe;
    }

    @Override
    public KeyframeType.KeyframeCreatePopup<PerspectiveKeyframe> createPopup() {
        return () -> {
            PerspectiveKeyframe keyframe = new PerspectiveKeyframe(PerspectiveMode.THIRD_PERSON_BACK);
            PerspectiveKeyframe.applyToPreview(keyframe.perspective);
            return keyframe;
        };
    }

    /**
     * Always supported: the default implementation asks the handler whether it accepts our change
     * class, and {@code MinecraftKeyframeHandler} keeps a private whitelist of vanilla change types
     * that our class can never be part of. Applying only touches the client camera options, so no
     * handler-specific state is needed.
     */
    @Override
    public boolean supportsHandler(KeyframeHandler handler) {
        return handler != null;
    }

    /** A perspective cannot be blended - hide the interpolation selector in the UI. */
    @Override
    public boolean allowChangingInterpolationType() {
        return false;
    }

    @Override
    public boolean hasCustomKeyframeChangeCalculation() {
        return true;
    }

    @Override
    public KeyframeChange customKeyframeChange(TreeMap<Integer, Keyframe> keyframes, float tick) {
        if (keyframes == null || keyframes.isEmpty()) {
            PerspectiveMode.clearOverride();
            return null;
        }
        Map.Entry<Integer, Keyframe> entry = keyframes.floorEntry((int) tick);
        if (entry == null) {
            // Playhead sits before the first node: the recorded nodes stay in charge.
            PerspectiveMode.clearOverride();
            return null;
        }
        Keyframe keyframe = entry.getValue();
        if (keyframe instanceof PerspectiveKeyframe perspectiveKeyframe) {
            return new KeyframeChangePerspective(perspectiveKeyframe.perspective);
        }
        return null;
    }
}