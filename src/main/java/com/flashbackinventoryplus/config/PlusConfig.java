package com.flashbackinventoryplus.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import com.flashbackinventoryplus.FlashbackInventoryPlus;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Flat JSON config; nothing here is ever written into the replay file. */
public final class PlusConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static PlusConfig instance;

    // --- recording ------------------------------------------------------
    public boolean recordGui = true;
    public boolean recordKeys = true;
    public boolean recordText = true;
    public boolean recordContainers = true;
    public int containerScanRadius = 12;
    public int keyframeIntervalTicks = 40;

    // --- replay ---------------------------------------------------------
    public boolean replayGuiEnabled = true;
    /** Draw the real OS cursor bitmap at the recorded position. */
    public boolean systemCursor = true;
    /** Fallback cursor drawn when the system .cur cannot be decoded. */
    public boolean drawFallbackCursor = true;
    /** Reproduce the recording's GUI scale exactly, whatever the current options are. */
    public boolean preserveGuiScale = true;
    public int keyOverlayFadeTicks = 10;
    public boolean debugLog = false;
    /**
     * The checkbox in Flashback's export window. When off, a video export leaves the GUI replay
     * exactly as the viewer left it instead of switching it on for the duration of the run.
     */
    public boolean exportGuiReplay = true;

    /**
     * Whether the {@code Perspective} keyframe track may drive the camera. The matching checkbox
     * lives next to the GUI replay one in Flashback's export window; when off, a Perspective track is
     * ignored and the recorded F5 nodes keep the camera.
     */
    public boolean perspectiveKeyframes = true;

    /**
     * Let a rebuilt screen live a real screen lifecycle during replay: {@code added()} once,
     * {@code tick()} once per replay tick, and {@code minecraft.screen} pointed at it while it
     * renders. Mod screens that animate on open, or that only draw when they believe they are the
     * current screen, need this; turn it off to fall back to pure manual rendering.
     */
    public boolean realOpenScreens = true;

    public static PlusConfig get() {
        if (instance == null) {
            instance = load();
        }
        return instance;
    }

    private static PlusConfig load() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("flashbackinventoryplus.json");
        PlusConfig config = new PlusConfig();
        if (Files.exists(path)) {
            try {
                PlusConfig parsed = GSON.fromJson(Files.readString(path), PlusConfig.class);
                if (parsed != null) {
                    config = parsed;
                }
            } catch (IOException | JsonSyntaxException e) {
                FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] config read failed, using defaults", e);
            }
        }
        config.save(path);
        return config;
    }

    public void save(Path path) {
        try {
            Files.createDirectories(path.getParent());
            Files.writeString(path, GSON.toJson(this));
        } catch (IOException e) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] config write failed", e);
        }
    }

    public void save() {
        save(FabricLoader.getInstance().getConfigDir().resolve("flashbackinventoryplus.json"));
    }
}
