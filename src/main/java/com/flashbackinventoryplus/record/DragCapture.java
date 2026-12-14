package com.flashbackinventoryplus.record;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Records a drag-split ("hold a mouse button and sweep across slots") as the ordered list of slots
 * the cursor touched, plus the two numbers needed to redraw the sweep frame by frame.
 *
 * <p>Why the order has to be captured on the client: in 1.21.1 the screen keeps the touched slots in
 * its own {@code quickCraftSlots} set while the mouse is down and only forwards them to
 * {@code AbstractContainerMenu.clicked} when the button is released, so the menu - and therefore the
 * server - sees the whole gesture as one click. Sampling slot contents per tick can never show the
 * process, and there is no per-slot ordering left in the menu afterwards.</p>
 *
 * <p>Everything here runs on the render thread only. The earlier implementation hooked
 * {@code AbstractContainerMenu.clicked}, which is also reached from
 * {@code ServerGamePacketListenerImpl.handleContainerClick} on the integrated server thread, so the
 * static state was mutated by two threads at once and publishing threw
 * {@code ConcurrentModificationException}. The hooks now live on {@code AbstractContainerScreen},
 * a client-only class; the methods are still synchronized so a stray caller can never corrupt the
 * sweep in progress.</p>
 */
public final class DragCapture {

    /** Slot indices in sweep order. Insertion-ordered so the animation follows the cursor. */
    private static final Set<Integer> ORDER = new LinkedHashSet<>();

    /** Stack size on the cursor when the drag started - the amount being spread. */
    private static int carriedStart;

    /** Vanilla quick-craft type: 0 = even split, 1 = one item each, 2 = fill up to the stack limit. */
    private static int quickCraftType = -1;

    private static boolean active;

    /** Finished sweep waiting to be attached to the next recorded GUI frame. */
    private static String pending;

    private DragCapture() {
    }

    /** Starts a new sweep; called the moment the screen enters quick-craft mode. */
    public static synchronized void begin(int carriedCount, int type) {
        ORDER.clear();
        carriedStart = Math.max(0, carriedCount);
        quickCraftType = type;
        active = true;
    }

    /**
     * Merges the slots vanilla currently considers touched.
     *
     * <p>Called once per drag event. Slots already recorded are ignored, so the ones that appear here
     * for the first time are exactly the ones the cursor just swept over - which is how the true
     * sweep order is recovered from a set that itself has no order.</p>
     */
    public static synchronized void sync(int[] slotIndices) {
        if (!active || slotIndices == null) {
            return;
        }
        for (int index : slotIndices) {
            if (index >= 0) {
                ORDER.add(index);
            }
        }
    }

    /**
     * The sweep as it stands right now, or {@code null} when no drag is in progress.
     *
     * <p>Published every tick while the button is still down. This is what makes the replay show the
     * split <em>while</em> the cursor sweeps: the menu only receives the whole gesture on release, so
     * per-tick slot sampling cannot see the progress, and anything derived from the finished sweep can
     * only be shown after the fact - which reads as "the items appear a second late".</p>
     */
    public static synchronized String snapshot() {
        if (!active || ORDER.isEmpty()) {
            return null;
        }
        return build(quickCraftType, carriedStart, ORDER);
    }

    /**
     * Publishes the sweep. A single touched slot is indistinguishable from a normal click, so only
     * sweeps of two or more slots are kept - that is exactly the gesture the replay is missing.
     */
    public static synchronized void release() {
        if (!active) {
            return;
        }
        active = false;
        if (ORDER.size() >= 2) {
            pending = build(quickCraftType, carriedStart, ORDER);
        }
        ORDER.clear();
    }

    /** {@code type:carried:slot,slot,...} - the shape both the live snapshot and the final sweep use. */
    private static String build(int type, int carried, Iterable<Integer> slots) {
        StringBuilder builder = new StringBuilder();
        builder.append(type).append(':').append(carried).append(':');
        boolean first = true;
        for (Integer index : slots) {
            if (!first) {
                builder.append(',');
            }
            builder.append(index);
            first = false;
        }
        return builder.toString();
    }

    /** Hands the most recent finished sweep to the recorder, or {@code null} if there is none. */
    public static synchronized String takePending() {
        String value = pending;
        pending = null;
        return value;
    }

    /** Drops any half-finished sweep, e.g. when the screen closed mid-drag. */
    public static synchronized void reset() {
        ORDER.clear();
        active = false;
        pending = null;
        quickCraftType = -1;
        carriedStart = 0;
    }
}