package com.flashbackinventoryplus.store;

import com.flashbackinventoryplus.data.ContainerSnapshot;
import com.flashbackinventoryplus.data.DeathInfo;
import com.flashbackinventoryplus.data.GuiFrame;
import com.flashbackinventoryplus.data.KeySnapshot;
import com.flashbackinventoryplus.data.PlayerState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Every recorded channel, keyed by player (or container) and resolved by replay tick. */
public final class ReplayGuiStore {

    private record PlayerKey(UUID uuid, ResourceKey<Level> dimension) {
    }

    private record ContainerKey(String dimension, BlockPos pos) {
    }

    private record Timed<T>(int tick, T value) {
    }

    private static volatile int lastGuiTick = -1;
    private static volatile boolean firstGuiFrameSeen = true;
    private static final ConcurrentHashMap<PlayerKey, GuiTimeline> GUI = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<PlayerKey, List<Timed<PlayerState>>> PLAYER = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<ContainerKey, List<Timed<ContainerSnapshot>>> CONTAINERS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<PlayerKey, List<Timed<KeySnapshot>>> KEYS = new ConcurrentHashMap<>();
    /** Cursor traces: one interleaved x,y array per recording tick (50 Hz sampling). */
    private static final ConcurrentHashMap<PlayerKey, java.util.Map<Integer, float[]>> MOUSE = new ConcurrentHashMap<>();
    /**
     * Shoulder camera traces: one interleaved {@code x, y, z, yaw, pitch} array per recording tick,
     * sampled at 60 Hz while the shoulder perspective was active. Empty for every recording that
     * never used the shoulder view.
     */
    private static final ConcurrentHashMap<PlayerKey, java.util.Map<Integer, double[]>> CAMERA =
            new ConcurrentHashMap<>();
    /** Death records: one per death, latest at-or-before a tick wins. */
    private static final ConcurrentHashMap<PlayerKey, List<Timed<DeathInfo>>> DEATH = new ConcurrentHashMap<>();
    /** The /title overlay: one record per tick while it is on screen, latest wins. */
    private static final ConcurrentHashMap<PlayerKey, List<Timed<com.flashbackinventoryplus.data.TitleData>>> TITLE =
            new ConcurrentHashMap<>();
    /** HUD text above the hotbar (action bar line + recent chat): one record per change. */
    private static final ConcurrentHashMap<PlayerKey, List<Timed<com.flashbackinventoryplus.data.HudTextData>>> HUD_TEXT =
            new ConcurrentHashMap<>();
    /** Short UI sounds fired on a tick (button clicks...): all sounds of one tick play together. */
    private static final ConcurrentHashMap<PlayerKey, java.util.Map<Integer, List<com.flashbackinventoryplus.data.SoundData>>> SOUNDS =
            new ConcurrentHashMap<>();
    /**
     * Client-local sounds (hurt, death, pickup, level-up...) with their world position, one bucket per
     * tick. These never travel as packets, so nothing else in the replay can restore them.
     */
    private static final ConcurrentHashMap<PlayerKey, java.util.Map<Integer, List<com.flashbackinventoryplus.data.LocalSoundData>>> LOCAL_SOUNDS =
            new ConcurrentHashMap<>();

    private ReplayGuiStore() {
    }

    // ------------------------------------------------------------------ writes

    public static void putGui(UUID uuid, ResourceKey<Level> dimension, GuiFrame frame) {
        // A tick going backwards means Flashback reloaded the file (new replay, or a seek): every
        // timeline has to be rebuilt from the actions that are about to be replayed.
        if (frame.tick < lastGuiTick) {
            clear();
            com.flashbackinventoryplus.replay.ReplayGuiController.reset();
        }
        if (firstGuiFrameSeen) {
            firstGuiFrameSeen = false;
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] replay contains GUI data: first frame at tick {} ({})",
                    frame.tick, frame.screenClass);
        }
        lastGuiTick = frame.tick;
        GUI.computeIfAbsent(new PlayerKey(uuid, dimension), k -> new GuiTimeline()).add(frame);
    }

    /** Diagnostic string for the toggle log: how much GUI data is loaded for this player. */
    public static String describe(UUID uuid, ResourceKey<Level> dimension, int tick) {
        GuiTimeline exact = GUI.get(new PlayerKey(uuid, dimension));
        PlayerKey resolved = resolveGuiKey(uuid, dimension);
        GuiTimeline timeline = exact != null ? exact : (resolved == null ? null : GUI.get(resolved));
        if (timeline == null) {
            return "guiFrames=0 (no timeline for " + uuid + " in " + dimension.location() + ")"
                    + (GUI.isEmpty() ? "" : " keys=" + GUI.keySet());
        }
        return "guiFrames=" + timeline.size() + " lastGuiTick=" + lastGuiTick
                + " replayTick=" + tick + " guiOpenNow=" + (timeline.stateAt(tick) != null)
                + (resolved != null && exact == null ? " viaFallback=" + resolved : "");
    }

    public static void putPlayerState(UUID uuid, ResourceKey<Level> dimension, int tick, PlayerState state) {
        add(PLAYER, new PlayerKey(uuid, dimension), new Timed<>(tick, state));
    }

    public static void putContainer(int tick, ContainerSnapshot snapshot) {
        add(CONTAINERS, new ContainerKey(snapshot.dimension(), snapshot.pos()), new Timed<>(tick, snapshot));
    }

    public static void putKeys(UUID uuid, ResourceKey<Level> dimension, int tick, KeySnapshot snapshot) {
        add(KEYS, new PlayerKey(uuid, dimension), new Timed<>(tick, snapshot));
    }

    public static void putDeath(UUID uuid, ResourceKey<Level> dimension, int tick, DeathInfo info) {
        if (info == null) {
            return;
        }
        add(DEATH, new PlayerKey(uuid, dimension), new Timed<>(tick, info));
    }

    public static void putTitle(UUID uuid, ResourceKey<Level> dimension, int tick,
                                com.flashbackinventoryplus.data.TitleData data) {
        if (data == null) {
            return;
        }
        add(TITLE, new PlayerKey(uuid, dimension), new Timed<>(tick, data));
    }

    /** Records one short UI sound fired on this tick. */
    public static void putSound(UUID uuid, ResourceKey<Level> dimension, int tick,
                                com.flashbackinventoryplus.data.SoundData data) {
        if (data == null) {
            return;
        }
        SOUNDS.computeIfAbsent(new PlayerKey(uuid, dimension), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(tick, k -> new ArrayList<>())
                .add(data);
    }

    /** Sounds fired exactly on this tick (replayed once, not latest-wins). */
    public static List<com.flashbackinventoryplus.data.SoundData> soundsAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        PlayerKey key = resolveKey(SOUNDS, uuid, dimension);
        if (key == null) {
            return List.of();
        }
        java.util.Map<Integer, List<com.flashbackinventoryplus.data.SoundData>> map = SOUNDS.get(key);
        List<com.flashbackinventoryplus.data.SoundData> found = map == null ? null : map.get(tick);
        return found == null ? List.of() : found;
    }

    /** Records one client-local sound (hurt, death, pickup...) with the position it played from. */
    public static void putLocalSound(UUID uuid, ResourceKey<Level> dimension, int tick,
                                     com.flashbackinventoryplus.data.LocalSoundData data) {
        if (data == null) {
            return;
        }
        LOCAL_SOUNDS.computeIfAbsent(new PlayerKey(uuid, dimension), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(tick, k -> new ArrayList<>())
                .add(data);
    }

    /** Client-local sounds played exactly on this tick (each one replayed once, in recorded order). */
    public static List<com.flashbackinventoryplus.data.LocalSoundData> localSoundsAt(
            UUID uuid, ResourceKey<Level> dimension, int tick) {
        PlayerKey key = resolveKey(LOCAL_SOUNDS, uuid, dimension);
        if (key == null) {
            return List.of();
        }
        java.util.Map<Integer, List<com.flashbackinventoryplus.data.LocalSoundData>> map = LOCAL_SOUNDS.get(key);
        List<com.flashbackinventoryplus.data.LocalSoundData> found = map == null ? null : map.get(tick);
        return found == null ? List.of() : found;
    }

    /** The title overlay as it looked at this tick, or {@code null} when nothing was ever recorded. */
    public static com.flashbackinventoryplus.data.TitleData titleAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        return latestAt(TITLE, resolveKey(TITLE, uuid, dimension), tick);
    }

    public static void putHudText(UUID uuid, ResourceKey<Level> dimension, int tick,
                                  com.flashbackinventoryplus.data.HudTextData data) {
        if (data == null) {
            return;
        }
        add(HUD_TEXT, new PlayerKey(uuid, dimension), new Timed<>(tick, data));
    }

    /**
     * HUD text above the hotbar (action bar line + recent chat) at this tick.
     *
     * <p>Falls back to an empty snapshot when the recording predates this channel, so old files replay
     * exactly as before instead of showing something invented.</p>
     */
    public static com.flashbackinventoryplus.data.HudTextData hudTextAt(UUID uuid, ResourceKey<Level> dimension,
                                                                       int tick) {
        com.flashbackinventoryplus.data.HudTextData found =
                latestAt(HUD_TEXT, resolveKey(HUD_TEXT, uuid, dimension), tick);
        return found == null ? com.flashbackinventoryplus.data.HudTextData.EMPTY : found;
    }

    /**
     * Tick of the HUD record that {@link #hudTextAt} would return, so chat ages can be carried forward
     * after a seek instead of being frozen at capture time.
     */
    public static int hudTextRecordTick(UUID uuid, ResourceKey<Level> dimension, int tick) {
        PlayerKey key = resolveKey(HUD_TEXT, uuid, dimension);
        List<Timed<com.flashbackinventoryplus.data.HudTextData>> list = key == null ? null : HUD_TEXT.get(key);
        if (list == null) {
            return tick;
        }
        int best = Integer.MIN_VALUE;
        for (Timed<com.flashbackinventoryplus.data.HudTextData> entry : list) {
            if (entry.tick() <= tick && entry.tick() > best) {
                best = entry.tick();
            }
        }
        return best == Integer.MIN_VALUE ? tick : best;
    }

    /** The death record that applies at this tick, or {@code null} while the player is still alive. */
    public static DeathInfo deathAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        PlayerKey key = resolveKey(DEATH, uuid, dimension);
        if (key == null) {
            // No death was ever recorded (ConcurrentHashMap.get(null) would throw): alive the whole time.
            return null;
        }
        List<Timed<DeathInfo>> list = DEATH.get(key);
        if (list == null) {
            return null;
        }
        DeathInfo found = null;
        for (Timed<DeathInfo> entry : list) {
            if (entry.tick() <= tick) {
                found = entry.value();
            }
        }
        return found;
    }

    public static void putMouse(UUID uuid, ResourceKey<Level> dimension, int tick, float[] trace) {        if (trace == null || trace.length < 2) {
            return;
        }
        MOUSE.computeIfAbsent(new PlayerKey(uuid, dimension), k -> new java.util.concurrent.ConcurrentHashMap<>())
                .put(tick, trace);
    }

    /** Stores one tick's shoulder camera trace ({@code x, y, z, yaw, pitch} per sample). */
    public static void putCamera(UUID uuid, ResourceKey<Level> dimension, int tick, double[] trace) {
        if (trace == null || trace.length < com.flashbackinventoryplus.record.CameraSampler.FIELDS) {
            return;
        }
        CAMERA.computeIfAbsent(new PlayerKey(uuid, dimension), k -> new java.util.concurrent.ConcurrentHashMap<>())
                .put(tick, trace);
    }

    /** True when a shoulder camera trace exists for exactly this tick. */
    public static boolean hasCameraAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        PlayerKey key = resolveKey(CAMERA, uuid, dimension);
        if (key == null) {
            return false;
        }
        java.util.Map<Integer, double[]> traces = CAMERA.get(key);
        return traces != null && traces.get(tick) != null;
    }

    /**
     * Camera pose for this tick at the given partial progress, interpolated between the 60 Hz samples
     * of that tick. Yaw is interpolated the short way around so crossing +-180 does not spin the view.
     *
     * <p>Strictly this tick: a trace that stops because the shoulder view was turned off mid-recording
     * must not be carried forward, or the camera would freeze at the shoulder pose while the rest of
     * the recording is first person.</p>
     */
    public static boolean cameraAt(UUID uuid, ResourceKey<Level> dimension, int tick, float partial,
                                   double[] out) {
        PlayerKey key = resolveKey(CAMERA, uuid, dimension);
        if (key == null) {
            return false;
        }
        java.util.Map<Integer, double[]> traces = CAMERA.get(key);
        if (traces == null || traces.isEmpty()) {
            return false;
        }
        double[] trace = traces.get(tick);
        int fields = com.flashbackinventoryplus.record.CameraSampler.FIELDS;
        if (trace == null || trace.length < fields) {
            return false;
        }
        int count = trace.length / fields;
        double progress = Math.max(0.0f, Math.min(0.9999f, partial)) * count;
        int first = (int) Math.floor(progress);
        if (first >= count) {
            first = count - 1;
        }
        int second = Math.min(first + 1, count - 1);
        double fraction = progress - first;
        int a = first * fields;
        int b = second * fields;
        for (int i = 0; i < 3; i++) {
            out[i] = trace[a + i] + (trace[b + i] - trace[a + i]) * fraction;
        }
        out[3] = lerpAngle(trace[a + 3], trace[b + 3], fraction);
        out[4] = trace[a + 4] + (trace[b + 4] - trace[a + 4]) * fraction;
        return true;
    }

    /** Interpolates two yaw angles the short way around the circle. */
    private static double lerpAngle(double from, double to, double fraction) {
        double delta = ((to - from) % 360.0 + 540.0) % 360.0 - 180.0;
        return from + delta * fraction;
    }

    // ------------------------------------------------------------------ reads

    public static GuiState guiAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        GuiTimeline timeline = GUI.get(new PlayerKey(uuid, dimension));
        if (timeline == null) {
            PlayerKey fallback = resolveGuiKey(uuid, dimension);
            timeline = fallback == null ? null : GUI.get(fallback);
        }
        return timeline == null ? null : timeline.stateAt(tick);
    }

    public static PlayerState playerStateAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        return latestAt(PLAYER, resolvePlayerKey(PLAYER, uuid, dimension), tick);
    }

    public static ContainerSnapshot containerAt(String dimension, BlockPos pos, int tick) {
        return latestAt(CONTAINERS, new ContainerKey(dimension, pos), tick);
    }

    public static KeySnapshot keysAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        return latestAt(KEYS, resolvePlayerKey(KEYS, uuid, dimension), tick);
    }

    /**
     * Cursor position for this tick at the given partial progress, taken from the 50 Hz trace.
     * Returns {@code false} when the recording predates cursor traces; the caller then keeps the
     * per-tick position stored in the GUI frame.
     */
    public static boolean mouseAt(UUID uuid, ResourceKey<Level> dimension, int tick, float partial, float[] out) {
        PlayerKey key = resolveKey(MOUSE, uuid, dimension);
        if (key == null) {
            return false;
        }
        java.util.Map<Integer, float[]> traces = MOUSE.get(key);
        if (traces == null || traces.isEmpty()) {
            return false;
        }
        float[] trace = traces.get(tick);
        for (int back = 1; trace == null && back <= 5; back++) {
            trace = traces.get(tick - back);
        }
        if (trace == null || trace.length < 2) {
            return false;
        }
        int count = trace.length / 2;
        int index = (int) Math.floor(Math.max(0.0f, Math.min(0.9999f, partial)) * count);
        out[0] = trace[index * 2];
        out[1] = trace[index * 2 + 1];
        return true;
    }

    /** The player uuid whose GUI timeline is actually being used for this viewer/dimension. */    public static UUID resolvedGuiUuid(UUID uuid, ResourceKey<Level> dimension) {
        PlayerKey key = resolveKey(GUI, uuid, dimension);
        return key == null ? null : key.uuid();
    }

    /**
     * A recording stores the GUI timeline under the <em>recorded</em> player's uuid and dimension, but
     * while a replay is spectated {@code minecraft.player} is the flight-control stand-in - it can
     * carry a different uuid, and in a level change the dimension can lag behind. Looking up strictly
     * by both keys therefore silently returns nothing. Fall back to the dimension, then to the one
     * and only timeline in the store.
     */
    private static PlayerKey resolveGuiKey(UUID uuid, ResourceKey<Level> dimension) {
        return resolveKey(GUI, uuid, dimension);
    }

    private static <V> PlayerKey resolvePlayerKey(ConcurrentHashMap<PlayerKey, List<Timed<V>>> map,
                                                  UUID uuid, ResourceKey<Level> dimension) {
        return resolveKey(map, uuid, dimension);
    }

    private static <V> PlayerKey resolveKey(ConcurrentHashMap<PlayerKey, V> map,
                                            UUID uuid, ResourceKey<Level> dimension) {
        PlayerKey exact = new PlayerKey(uuid, dimension);
        if (map.containsKey(exact)) {
            return exact;
        }
        PlayerKey sameDimension = null;
        for (PlayerKey key : map.keySet()) {
            if (!key.dimension().equals(dimension)) {
                continue;
            }
            if (sameDimension != null) {
                sameDimension = null; // ambiguous, more than one candidate
                break;
            }
            sameDimension = key;
        }
        if (sameDimension != null) {
            return sameDimension;
        }
        return map.size() == 1 ? map.keySet().iterator().next() : null;
    }

    /** Tick of the last non-empty key snapshot within {@code within} ticks, or -1. */
    public static int lastHeldKeysTick(UUID uuid, ResourceKey<Level> dimension, int tick, int within) {
        PlayerKey key = resolvePlayerKey(KEYS, uuid, dimension);
        if (key == null) {
            return -1;
        }
        List<Timed<KeySnapshot>> list = KEYS.get(key);
        if (list == null) {
            return -1;
        }
        for (int i = list.size() - 1; i >= 0; i--) {
            Timed<KeySnapshot> t = list.get(i);
            if (t.tick() > tick) {
                continue;
            }
            if (tick - t.tick() > within) {
                return -1;
            }
            if (!t.value().keys().isEmpty()) {
                return t.tick();
            }
        }
        return -1;
    }

    public static void clear() {
        GUI.clear();
        PLAYER.clear();
        CONTAINERS.clear();
        KEYS.clear();
        MOUSE.clear();
        CAMERA.clear();
        DEATH.clear();
        TITLE.clear();
        HUD_TEXT.clear();
        SOUNDS.clear();
        LOCAL_SOUNDS.clear();
        lastGuiTick = -1;
        firstGuiFrameSeen = true;
    }

    // ------------------------------------------------------------------ helpers

    private static <K, V> void add(ConcurrentHashMap<K, List<Timed<V>>> map, K key, Timed<V> entry) {
        map.compute(key, (k, list) -> {
            List<Timed<V>> out = list == null ? new ArrayList<>() : list;
            out.add(entry);
            return out;
        });
    }

    private static <K, V> V latestAt(ConcurrentHashMap<K, List<Timed<V>>> map, K key, int tick) {
        if (key == null) {
            return null;
        }
        List<Timed<V>> list = map.get(key);
        if (list == null) {
            return null;
        }
        V found = null;
        int n = list.size();
        for (int i = 0; i < n; i++) {
            Timed<V> t = list.get(i);
            if (t.tick() <= tick) {
                found = t.value();
            }
        }
        return found;
    }
}
