package com.flashbackinventoryplus.keyframe;

import com.moulberry.flashback.keyframe.Keyframe;
import com.moulberry.flashback.state.EditorScene;
import com.moulberry.flashback.state.EditorState;
import com.moulberry.flashback.state.EditorStateManager;
import com.moulberry.flashback.state.KeyframeTrack;

import java.util.Map;

/**
 * Reads the {@code Perspective} track of the project that is open right now, straight from
 * Flashback's editor state.
 *
 * <p>Why reading instead of being pushed: Flashback applies keyframes to a {@code KeyframeHandler},
 * and only while its own preview/export loop runs. Anything that asked "is a keyframe active?"
 * through a timestamp therefore lagged one frame, survived seeking, and - worst of all - could not
 * tell "no node before the playhead" (recorded F5 nodes must win) from "a node with value 1"
 * (first person must win). Reading the track every frame makes the answer exact and stateless.</p>
 */
public final class PerspectiveTrack {

    private PerspectiveTrack() {
    }

    /**
     * The perspective this tick should use, or {@code null} when the recorded F5 nodes are in charge
     * (no project open, no perspective track, track disabled, or the playhead sits before the first
     * node).
     */
    public static Integer valueAt(int tick) {
        try {
            EditorState state = EditorStateManager.getCurrent();
            if (state == null) {
                return null;
            }
            long stamp = state.acquireRead();
            try {
                EditorScene scene = state.getCurrentScene(tick);
                if (scene == null || scene.keyframeTracks == null) {
                    return null;
                }
                for (KeyframeTrack track : scene.keyframeTracks) {
                    if (track == null || !track.enabled) {
                        continue;
                    }
                    if (track.keyframeType == null || !"perspective".equals(track.keyframeType.id())) {
                        continue;
                    }
                    if (track.keyframesByTick == null || track.keyframesByTick.isEmpty()) {
                        continue;
                    }
                    Map.Entry<Integer, Keyframe> entry = track.keyframesByTick.floorEntry(tick);
                    if (entry == null) {
                        // Playhead left of the first node: the recorded F5 nodes own the camera.
                        return null;
                    }
                    if (entry.getValue() instanceof PerspectiveKeyframe keyframe) {
                        return keyframe.perspective;
                    }
                    return null;
                }
                return null;
            } finally {
                state.release(stamp);
            }
        } catch (Throwable t) {
            // Flashback not initialised, project closing, wrong thread: fall back to the recording.
            return null;
        }
    }

    /** Tick of the first node on the track, or -1 when there is none (used for logging). */
    public static int firstTick(int tick) {
        try {
            EditorState state = EditorStateManager.getCurrent();
            if (state == null) {
                return -1;
            }
            long stamp = state.acquireRead();
            try {
                EditorScene scene = state.getCurrentScene(tick);
                if (scene == null || scene.keyframeTracks == null) {
                    return -1;
                }
                for (KeyframeTrack track : scene.keyframeTracks) {
                    if (track != null && track.keyframeType != null && "perspective".equals(track.keyframeType.id())
                            && track.keyframesByTick != null && !track.keyframesByTick.isEmpty()) {
                        return track.keyframesByTick.firstKey();
                    }
                }
                return -1;
            } finally {
                state.release(stamp);
            }
        } catch (Throwable t) {
            return -1;
        }
    }
}
