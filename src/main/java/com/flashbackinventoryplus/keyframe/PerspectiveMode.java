package com.flashbackinventoryplus.keyframe;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;

/**
 * The camera perspective a {@link PerspectiveKeyframe} asks for.
 *
 * <p>Values are the ones the user settled on, and they are <em>not</em> the enum order of
 * {@link CameraType} - everything is mapped explicitly:</p>
 * <ul>
 *   <li>1 = first person</li>
 *   <li>2 = third person, back view (the camera behind the player)</li>
 *   <li>3 = third person, front view (the "mirrored" F5 state)</li>
 * </ul>
 *
 * <p>4 (shoulder view) is <b>not</b> a keyframe value any more. A shoulder camera cannot be
 * synthesized from the player pose: its framing is whatever Shoulder Surfing computed live, with its
 * own offsets, collision push-in and shoulder side, none of which is in the recording. Offering it as
 * a keyframe just produced an invented camera. It is now reachable only one way - from a recorded
 * 60 Hz camera trace (see {@code ReplayGuiController.shoulderCameraActive}). Legacy nodes that still
 * carry 4 silently degrade to 3, so old projects keep loading and playing.</p>
 *
 * <p>Ownership: when the {@code Perspective} track has a node at or before the playhead, the track
 * owns the camera for the whole timeline; before the first node the recorded F5 nodes stay in
 * charge. That decision is made per frame from the track itself
 * ({@link PerspectiveTrack#valueAt(int)}), not from "somebody called me recently", so seeking back
 * and forth cannot leave a stale value behind.</p>
 */
public final class PerspectiveMode {

    public static final int NONE = 0;
    public static final int FIRST_PERSON = 1;
    public static final int THIRD_PERSON_BACK = 2;
    public static final int THIRD_PERSON_FRONT = 3;
    /** Internal only: never offered as a keyframe, set while a recorded camera trace is replayed. */
    public static final int SHOULDER = 4;

    private static final String SSR_PERSPECTIVE = "com.github.exopandora.shouldersurfing.api.client.Perspective";
    private static final String SSR_API = "com.github.exopandora.shouldersurfing.api.client.IShoulderSurfing";

    /** Value the track wants right now; {@link #NONE} means "the recorded F5 nodes are in charge". */
    private static volatile int override = NONE;
    private static int lastLogged = NONE;

    /**
     * Wall clock of the last write that came from Flashback's own keyframe pass.
     *
     * <p>Only Flashback knows the real playhead in the timeline's own time base. FIP therefore lets
     * that pass own the value and only *reads* it; clearing it every frame from a second, independent
     * track read made the two disagree once per frame (the log alternated between
     * {@code 4 (shoulder)} and {@code released} sixty times a second, and the camera flipped with it).
     * The stamp is what lets the reader notice that the owner has gone away - track deleted, track
     * disabled, project closed - without ever racing it.</p>
     */
    private static volatile long lastTrackWriteMillis;

    private static Boolean ssrInstalled;
    private static java.lang.reflect.Method ssrCurrentMethod;

    private PerspectiveMode() {
    }

    /**
     * Keeps a <em>keyframe</em> value inside 1..3. A stored 4 (a legacy node, or a hand-edited json)
     * degrades to third person front instead of switching to a shoulder camera nobody recorded;
     * anything else falls back to third person back.
     */
    public static int clamp(int value) {
        if (value >= FIRST_PERSON && value <= THIRD_PERSON_FRONT) {
            return value;
        }
        if (value == SHOULDER) {
            return THIRD_PERSON_FRONT;
        }
        return THIRD_PERSON_BACK;
    }

    /**
     * The value that can actually be shown. Keyframe values go through {@link #clamp}; the internal
     * shoulder request is the one exception - it depends only on whether Shoulder Surfing is here at
     * all, and without it falls back to third person front.
     */
    public static int effective(int value) {
        if (value == SHOULDER) {
            return shoulderSurfingInstalled() ? SHOULDER : THIRD_PERSON_FRONT;
        }
        return clamp(value);
    }

    /** Called when a {@code Perspective} node governs the current tick. */
    public static void setOverride(int value) {
        int next = clamp(value);
        override = next;
        lastTrackWriteMillis = System.currentTimeMillis();
        if (next != lastLogged) {
            lastLogged = next;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] perspective keyframe: {} ({})",
                    next, describe(next));
        }
    }

    /** Called when no node is at or before the playhead: the recorded F5 nodes take over again. */
    public static void clearOverride() {
        if (override != NONE) {
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] perspective keyframe: released, recorded F5 nodes take over");
        }
        override = NONE;
        lastLogged = NONE;
        lastTrackWriteMillis = 0L;
    }

    /**
     * True when the last value came from Flashback's keyframe pass so long ago that the pass is no
     * longer running for that track (deleted, disabled, or the project was closed). While a node owns
     * the playhead the pass writes every frame, so a whole second of silence means nobody owns it.
     */
    public static boolean trackWriteStale() {
        long stamp = lastTrackWriteMillis;
        return stamp == 0L || System.currentTimeMillis() - stamp > 1000L;
    }

    /** The value the track currently owns, or {@link #NONE}. */
    public static int override() {
        return override;
    }

    public static boolean hasOverride() {
        return override != NONE;
    }

    /** Human readable, for logs only. Switches on the raw value, so the internal shoulder says so. */
    public static String describe(int value) {
        if (value == SHOULDER) {
            return shoulderSurfingInstalled()
                    ? "shoulder (recorded trace only)"
                    : "shoulder -> third person front";
        }
        return switch (clamp(value)) {
            case FIRST_PERSON -> "first person";
            case THIRD_PERSON_FRONT -> "third person front";
            default -> "third person back";
        };
    }

    /** Shoulder Surfing Reloaded present? The internal shoulder request needs it. */
    public static boolean shoulderSurfingInstalled() {
        Boolean cached = ssrInstalled;
        if (cached != null) {
            return cached;
        }
        boolean installed;
        try {
            Class.forName(SSR_PERSPECTIVE, false, PerspectiveMode.class.getClassLoader());
            installed = true;
        } catch (Throwable t) {
            installed = false;
        }
        ssrInstalled = installed;
        return installed;
    }

    /**
     * True while Shoulder Surfing is really showing its shoulder camera.
     *
     * <p>Used by the recording side to decide whether a camera trace is worth keeping: the trace is
     * only written while this answers {@code true}, so switching the shoulder view off mid-recording
     * simply stops the trace instead of freezing a stale camera pose into the file.</p>
     */
    public static boolean shoulderActive() {
        if (!shoulderSurfingInstalled()) {
            return false;
        }
        String current = currentSsrPerspective();
        return "SHOULDER_SURFING".equals(current);
    }

    /** Name of Shoulder Surfing's current perspective, or {@code null} when it cannot be read. */
    private static String currentSsrPerspective() {
        try {
            java.lang.reflect.Method method = ssrCurrentMethod;
            if (method == null) {
                method = Class.forName(SSR_PERSPECTIVE).getMethod("current");
                method.setAccessible(true);
                ssrCurrentMethod = method;
            }
            Object current = method.invoke(null);
            return current instanceof Enum<?> value ? value.name() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Sets the camera type for a perspective value. Called every frame while the track owns the
     * camera, and once immediately when a node is created or edited so the preview jumps at once.
     *
     * <p>Threading: Flashback evaluates keyframe changes on its replay server thread (its own handler
     * exposes {@code applyCameraPosition}/{@code applyFov}/{@code applyTimeOfDay} and writes them into
     * state the render thread reads). Writing {@code options.cameraType} and poking Shoulder Surfing
     * from that thread races {@code Camera.setup}, which reads the same value on the render thread
     * every frame - the camera then alternates between two positions, which reads as two worlds
     * overlapping. Off-thread calls are therefore coalesced onto the client thread.</p>
     */
    public static void apply(Minecraft minecraft, int value) {
        if (minecraft == null) {
            return;
        }
        boolean onClientThread = true;
        try {
            onClientThread = minecraft.isSameThread();
        } catch (Throwable ignored) {
            // no way to tell: treat it as the client thread, the old behaviour
        }
        if (!onClientThread) {
            queueApply(minecraft, value);
            return;
        }
        applyDirect(minecraft, value);
    }

    private static volatile int queuedValue;
    private static volatile boolean applyQueued;

    /** Hands an off-thread request to the client thread, keeping only the newest value. */
    private static void queueApply(Minecraft minecraft, int value) {
        queuedValue = value;
        if (applyQueued) {
            return;
        }
        applyQueued = true;
        if (!offThreadSeen) {
            offThreadSeen = true;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] perspective: change arrived off the client thread, queued to it");
        }
        try {
            minecraft.execute(() -> {
                applyQueued = false;
                applyDirect(Minecraft.getInstance(), queuedValue);
            });
        } catch (Throwable t) {
            applyQueued = false;
        }
    }

    private static volatile boolean offThreadSeen;

    private static void applyDirect(Minecraft minecraft, int value) {
        int mode = effective(value);
        CameraType type = switch (mode) {
            case FIRST_PERSON -> CameraType.FIRST_PERSON;
            case THIRD_PERSON_FRONT -> CameraType.THIRD_PERSON_FRONT;
            default -> CameraType.THIRD_PERSON_BACK;
        };
        try {
            minecraft.options.setCameraType(type);
        } catch (Throwable t) {
            return;
        }
        applySsr(mode);
    }

    /**
     * SSR ordinals: 0 FIRST_PERSON, 1 THIRD_PERSON_BACK, 2 THIRD_PERSON_FRONT, 3 SHOULDER_SURFING.
     * Kept in sync with the enum in ShoulderSurfing 5.3.1; a build that reorders it only loses the
     * visual flavour, never crashes (everything is reflective and swallowed).
     */
    private static void applySsr(int mode) {
        if (!shoulderSurfingInstalled()) {
            return;
        }
        int ordinal = switch (mode) {
            case FIRST_PERSON -> 0;
            case THIRD_PERSON_BACK -> 1;
            case THIRD_PERSON_FRONT -> 2;
            default -> 3;
        };
        try {
            Class<?> perspectiveClass = Class.forName(SSR_PERSPECTIVE);
            Object[] values = (Object[]) perspectiveClass.getMethod("values").invoke(null);
            if (ordinal >= values.length) {
                return;
            }
            String target = ((Enum<?>) values[ordinal]).name();
            // Called every frame; asking for the perspective that is already in effect makes the mod
            // reset its own smoothing state each frame, which shows up as a trembling camera.
            if (target.equals(currentSsrPerspective())) {
                return;
            }
            Class<?> api = Class.forName(SSR_API);
            Object instance = api.getMethod("getInstance").invoke(null);
            api.getMethod("changePerspective", perspectiveClass).invoke(instance, values[ordinal]);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.debug(
                    "[FlashbackInventory+] perspective: shoulder surfing API refused the change", t);
        }
    }
}