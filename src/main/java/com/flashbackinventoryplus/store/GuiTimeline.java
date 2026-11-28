package com.flashbackinventoryplus.store;

import com.flashbackinventoryplus.data.GuiFrame;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-player timeline of GUI frames.
 * <p>
 * Frames arrive in tick order while the replay is being read. Reconstructing a tick means finding
 * the latest frame at or before it, walking back to the nearest keyframe and applying deltas
 * forward from there. Forward playback therefore costs O(1) per tick thanks to the cached state.
 */
final class GuiTimeline {

    private final List<GuiFrame> frames = new ArrayList<>();
    private int cachedIndex = -1;
    private GuiState cached;

    synchronized void add(GuiFrame frame) {
        frames.add(frame);
    }

    synchronized GuiState stateAt(int tick) {
        int idx = indexAtOrBefore(tick);
        if (idx < 0) {
            return null;
        }
        if (cached != null && idx >= cachedIndex) {
            for (int i = cachedIndex + 1; i <= idx; i++) {
                cached.apply(frames.get(i));
            }
        } else {
            int key = idx;
            while (key > 0 && !frames.get(key).keyframe) {
                key--;
            }
            GuiState state = new GuiState();
            for (int i = key; i <= idx; i++) {
                state.apply(frames.get(i));
            }
            cached = state;
        }
        cachedIndex = idx;
        return cached.open ? cached : null;
    }

    private int indexAtOrBefore(int tick) {
        int lo = 0;
        int hi = frames.size() - 1;
        int found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int t = frames.get(mid).tick;
            if (t <= tick) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    synchronized int size() {
        return frames.size();
    }

    synchronized void clear() {
        frames.clear();
        cached = null;
        cachedIndex = -1;
    }
}
