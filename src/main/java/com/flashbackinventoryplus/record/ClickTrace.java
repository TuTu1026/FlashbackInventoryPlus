package com.flashbackinventoryplus.record;

/**
 * The mouse click that opened (or re-opened) a screen, kept for a few ticks so the recorder can put
 * it on the frame that actually carries the new screen.
 *
 * <p>A click is the only thing that survives when a screen cannot be rebuilt: the recorded object
 * graph of, say, a recipe page is empty (its content is computed from the client-side index at the
 * moment the click happens), but the click itself is a fact. Recording it lets the replay ask the
 * mod to open that screen again instead of trying to fake it.</p>
 *
 * <p>The click is not consumed at once, and that is deliberate: the recorder ticks at the end of the
 * frame, so a click handled during that frame is seen while {@code minecraft.screen} is still the old
 * screen, and the new screen's keyframe - which is the only frame that replaces the field map - comes
 * one frame later. A single-shot drain therefore dropped exactly the click that mattered.</p>
 *
 * <p>The class name is captured at click time, not at drain time, for the same reason.</p>
 */
public final class ClickTrace {

    /** How many recorder ticks one click stays available. */
    private static final int LIFETIME = 5;

    /** screenClass|x|y|button, or null when nothing was clicked recently. */
    private static String pending;
    /** Recorder polls since the click; negative when there is no click. */
    private static int age = -1;

    private ClickTrace() {
    }

    public static void note(String screenClass, double x, double y, int button) {
        if (screenClass == null || screenClass.isEmpty()) {
            return;
        }
        pending = screenClass + "|" + (int) Math.round(x) + "|" + (int) Math.round(y) + "|" + button;
        age = 0;
        com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                "[FlashbackInventory+] click on {} at {},{} button {}", screenClass,
                (int) Math.round(x), (int) Math.round(y), button);
    }

    /**
     * Returns the click still worth recording this tick, or null. The same click is returned for a
     * few ticks so the frame that opens the next screen can carry it.
     */
    public static String poll() {
        if (pending == null || age < 0) {
            return null;
        }
        String value = pending;
        age++;
        if (age > LIFETIME) {
            pending = null;
            age = -1;
        }
        return value;
    }

    public static void reset() {
        pending = null;
        age = -1;
    }
}