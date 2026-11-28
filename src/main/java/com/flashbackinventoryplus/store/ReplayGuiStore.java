package com.flashbackinventoryplus.store;

import com.flashbackinventoryplus.data.ContainerSnapshot;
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
        GuiTimeline timeline = GUI.get(new PlayerKey(uuid, dimension));
        if (timeline == null) {
            return "guiFrames=0 (no timeline for " + uuid + " in " + dimension.location() + ")";
        }
        return "guiFrames=" + timeline.size() + " lastGuiTick=" + lastGuiTick
                + " replayTick=" + tick + " guiOpenNow=" + (timeline.stateAt(tick) != null);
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

    // ------------------------------------------------------------------ reads

    public static GuiState guiAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        GuiTimeline timeline = GUI.get(new PlayerKey(uuid, dimension));
        return timeline == null ? null : timeline.stateAt(tick);
    }

    public static PlayerState playerStateAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        return latestAt(PLAYER, new PlayerKey(uuid, dimension), tick);
    }

    public static ContainerSnapshot containerAt(String dimension, BlockPos pos, int tick) {
        return latestAt(CONTAINERS, new ContainerKey(dimension, pos), tick);
    }

    public static KeySnapshot keysAt(UUID uuid, ResourceKey<Level> dimension, int tick) {
        return latestAt(KEYS, new PlayerKey(uuid, dimension), tick);
    }

    /** Tick of the last non-empty key snapshot within {@code within} ticks, or -1. */
    public static int lastHeldKeysTick(UUID uuid, ResourceKey<Level> dimension, int tick, int within) {
        List<Timed<KeySnapshot>> list = KEYS.get(new PlayerKey(uuid, dimension));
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
