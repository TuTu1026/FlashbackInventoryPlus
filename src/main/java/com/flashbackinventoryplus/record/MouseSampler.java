package com.flashbackinventoryplus.record;

import net.minecraft.client.Minecraft;

import java.util.ArrayList;
import java.util.List;

/**
 * 50 Hz cursor sampling.
 *
 * <p>The GUI timeline only carries one cursor position per <em>tick</em> (20 Hz), which is why a
 * replayed pointer visibly steps. Between two ticks the mouse actually moves ~2.5 times, so we sample
 * the scaled cursor once every 20 ms from the render loop, buffer the samples for the current tick,
 * and ship the whole tick's trace as one action. The replay distributes those samples evenly over the
 * tick's partial progress, which restores the 50 Hz motion.</p>
 *
 * <p>Deliberately contains <b>no</b> Flashback reference: it is called from the very first rendered
 * frame (via {@code GuiMixin}), and touching Flashback's classes that early makes its ImGui font
 * atlas assert and kills the game on the title screen. The recorder merely flips {@link #armed}.</p>
 */
public final class MouseSampler {

    private static final long INTERVAL_NANOS = 16_666_667L; // 60 Hz
    private static final int MAX_SAMPLES_PER_TICK = 80;

    private static final List<float[]> SAMPLES = new ArrayList<>();
    private static volatile boolean armed;
    private static long lastSampleNanos;

    private MouseSampler() {
    }

    public static void setArmed(boolean value) {
        armed = value;
        if (!value) {
            synchronized (SAMPLES) {
                SAMPLES.clear();
            }
        }
    }

    public static boolean isArmed() {
        return armed;
    }

    /** Called once per rendered frame, before anything else in the HUD pass. */
    public static void sample() {
        if (!armed) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastSampleNanos < INTERVAL_NANOS) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.screen == null || minecraft.level == null || minecraft.player == null) {
            return;
        }
        lastSampleNanos = now;
        int x = scaledX(minecraft);
        int y = scaledY(minecraft);
        synchronized (SAMPLES) {
            if (SAMPLES.size() < MAX_SAMPLES_PER_TICK) {
                SAMPLES.add(new float[]{x, y});
            }
        }
    }

    /** Hands the samples of the tick that just ended to the caller as an interleaved x,y array. */
    public static float[] drain() {
        synchronized (SAMPLES) {
            if (SAMPLES.isEmpty()) {
                return null;
            }
            float[] trace = new float[SAMPLES.size() * 2];
            for (int i = 0; i < SAMPLES.size(); i++) {
                float[] sample = SAMPLES.get(i);
                trace[i * 2] = sample[0];
                trace[i * 2 + 1] = sample[1];
            }
            SAMPLES.clear();
            return trace.length >= 4 ? trace : null;
        }
    }

    public static void reset() {
        synchronized (SAMPLES) {
            SAMPLES.clear();
        }
        lastSampleNanos = 0L;
    }

    private static int scaledX(Minecraft minecraft) {
        double x = minecraft.mouseHandler.xpos();
        return (int) (x * minecraft.getWindow().getGuiScaledWidth()
                / Math.max(1, minecraft.getWindow().getScreenWidth()));
    }

    private static int scaledY(Minecraft minecraft) {
        double y = minecraft.mouseHandler.ypos();
        return (int) (y * minecraft.getWindow().getGuiScaledHeight()
                / Math.max(1, minecraft.getWindow().getScreenHeight()));
    }
}
