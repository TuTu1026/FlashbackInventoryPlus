package com.flashbackinventoryplus.record;

import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 60 Hz camera sampling for the shoulder view.
 *
 * <p>Shoulder Surfing is a camera mod, not a replay-friendly one: its view is "player pose + an
 * offset the mod computes from its own config, collision, lean and aiming state". Replaying that by
 * re-running the mod cannot be exact - the replay has no aiming state, a different config may be
 * installed, and the offsets that were in effect while recording are not part of the recording. The
 * only way to reproduce what the player actually saw is to sample the finished camera pose.</p>
 *
 * <p>So while recording (and only while the shoulder perspective is really active) the camera is
 * sampled every 16.7 ms, buffered per tick, and shipped as one action per tick - the same shape the
 * 50 Hz cursor trace already uses. {@code Camera.setup} runs after every other camera modifier, so
 * the sample is the final pose the frame was rendered with, whoever produced it.</p>
 *
 * <p>Nothing here is recorded when the shoulder view is off: a recording made in first or third
 * person keeps replaying through Flashback's own camera path, exactly as before.</p>
 */
public final class CameraSampler {

    /** Values per sample: position x, y, z, view yaw, view pitch. */
    public static final int FIELDS = 5;

    private static final long INTERVAL_NANOS = 16_666_667L; // 60 Hz
    private static final int MAX_SAMPLES_PER_TICK = 80;

    private static final List<double[]> SAMPLES = new ArrayList<>();
    private static volatile boolean armed;
    private static long lastSampleNanos;

    private CameraSampler() {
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

    /** Called from {@code Camera.setup} after every other camera modifier has run. */
    public static void sample(Camera camera) {
        if (!armed || camera == null) {
            return;
        }
        if (!com.flashbackinventoryplus.keyframe.PerspectiveMode.shoulderActive()) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastSampleNanos < INTERVAL_NANOS) {
            return;
        }
        Vec3 position = camera.getPosition();
        if (position == null) {
            return;
        }
        lastSampleNanos = now;
        double[] sample = new double[]{
                position.x, position.y, position.z,
                camera.getYRot(), camera.getXRot()
        };
        synchronized (SAMPLES) {
            if (SAMPLES.size() < MAX_SAMPLES_PER_TICK) {
                SAMPLES.add(sample);
            }
        }
    }

    /**
     * Hands the samples of the tick that just ended to the caller, interleaved as
     * {@code x, y, z, yaw, pitch}. Returns {@code null} when nothing was sampled, which is exactly
     * what a shoulder-free recording produces.
     */
    public static double[] drain() {
        synchronized (SAMPLES) {
            if (SAMPLES.isEmpty()) {
                return null;
            }
            double[] trace = new double[SAMPLES.size() * FIELDS];
            for (int i = 0; i < SAMPLES.size(); i++) {
                double[] sample = SAMPLES.get(i);
                System.arraycopy(sample, 0, trace, i * FIELDS, FIELDS);
            }
            SAMPLES.clear();
            return trace;
        }
    }

    public static void reset() {
        synchronized (SAMPLES) {
            SAMPLES.clear();
        }
        lastSampleNanos = 0L;
    }
}