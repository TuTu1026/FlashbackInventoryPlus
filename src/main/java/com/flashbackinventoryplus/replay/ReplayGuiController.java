package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.KeySnapshot;
import com.flashbackinventoryplus.data.PlayerState;
import com.flashbackinventoryplus.store.GuiState;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;

import java.util.UUID;

/**
 * Drives the replay side: resolves the recorded GUI state for the current replay tick, rebuilds
 * the real Screen when a new GUI session starts, restores the player state, and renders the screen
 * inside the replay's own GUI pass.
 */
public final class ReplayGuiController {

    /** Toggled by the ` key. Starts off; the chip in the corner says FIP: ON / FIP: OFF. */
    public static volatile boolean enabled = false;

    /**
     * Replay state cached once per client tick. Render code must never touch Flashback directly:
     * {@code Gui.render} runs before the first tick, and loading Flashback's classes that early
     * makes its ImGui font atlas assert and kills the game on the title screen.
     */
    private static volatile boolean replayLive;
    private static volatile int replayTickNow;

    private static Screen screen;
    private static AbstractContainerMenu menu;
    private static String screenKey = "";
    private static int boundSession = -1;
    private static int lastWidth;
    private static int lastHeight;
    private static String lastLoggedFailure;
    private static String lastBuildNote = "";

    private ReplayGuiController() {
    }

    /** The single place where replay detection happens; drives everything the renderer reads. */
    public static void refreshReplayState() {
        boolean live = FlashbackBridge.isInReplay();
        replayLive = live;
        replayTickNow = live ? FlashbackBridge.replayTick() : 0;
    }

    public static boolean isReplayLive() {
        return replayLive;
    }

    public static int currentTick() {
        return replayTickNow;
    }

    /** True whenever the feature is on inside a replay: input is locked, the real cursor hidden. */
    public static boolean isTakeoverActive() {
        return enabled && PlusConfig.get().replayGuiEnabled && replayLive;
    }

    /**
     * Draws the reconstructed screen. While {@code FIP: ON} this is the whole HUD pass: the caller
     * cancels {@code Gui.render} whatever happens here, so a failed rebuild shows a dimmed screen
     * instead of leaking the vanilla HUD (the misplaced hotbar and hearts) into the replay.
     */
    public static boolean render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!isTakeoverActive()) {
            return false;
        }
        InputLock.frameTouch(minecraft);

        int screenW = minecraft.getWindow().getGuiScaledWidth();
        int screenH = minecraft.getWindow().getGuiScaledHeight();
        // Full-screen takeover: dim everything behind us so the replay reads as "this is the GUI the
        // player had open", not as a floating window over a live HUD.
        graphics.fill(0, 0, screenW, screenH, 0xB3000000);

        boolean drawn = drawRecordedGui(graphics, deltaTracker);
        if (!drawn) {
            // Nothing to show (no GUI open at this tick, or the rebuild failed): say so instead of
            // letting the frame look like a broken replay.
            renderStatusBadge(graphics);
        }
        return true;
    }

    /** The rebuilt screen itself plus the recorded pointer; {@code false} when nothing was drawn. */
    private static boolean drawRecordedGui(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return false;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return false;
        }
        int tick = replayTickNow;
        GuiState state = ReplayGuiStore.guiAt(camera.getUUID(), minecraft.level.dimension(), tick);
        if (state == null || !state.open) {
            return false;
        }

        LocalPlayer viewer = minecraft.player;
        PlayerState playerState = ReplayGuiStore.playerStateAt(camera.getUUID(), minecraft.level.dimension(), tick);
        PlayerMirror.Snapshot saved = null;
        try {
            if (playerState != null) {
                saved = PlayerMirror.capture(viewer);
                PlayerMirror.apply(viewer, playerState);
            }
            ensureScreen(state, viewer, minecraft);
            if (screen == null) {
                logOnce("cannot rebuild " + simpleName(state.screenClass) + " (" + lastBuildNote + ")", null);
                return false;
            }

            int recordedW = state.guiWidth > 0 ? state.guiWidth : minecraft.getWindow().getGuiScaledWidth();
            int recordedH = state.guiHeight > 0 ? state.guiHeight : minecraft.getWindow().getGuiScaledHeight();
            int currentW = minecraft.getWindow().getGuiScaledWidth();
            int currentH = minecraft.getWindow().getGuiScaledHeight();
            double scaleX = (double) currentW / Math.max(1, recordedW);
            double scaleY = (double) currentH / Math.max(1, recordedH);
            double scale = PlusConfig.get().preserveGuiScale ? Math.min(scaleX, scaleY) : 1.0d;

            if (screen.width != recordedW || screen.height != recordedH) {
                screen.init(minecraft, recordedW, recordedH);
                ReplayScreenFactory.initAuxiliaryComponents(screen);
                lastWidth = recordedW;
                lastHeight = recordedH;
            }

            // Keep the rebuilt menu in sync with the current frame (items can change every tick).
            if (menu != null) {
                ReplayScreenFactory.applySlots(menu, state);
            }
            ReplayScreenFactory.applyFields(screen, menu, state);

            float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
            graphics.pose().pushPose();
            try {
                if (scale != 1.0d) {
                    graphics.pose().scale((float) scale, (float) scale, 1.0f);
                }
                screen.render(graphics, state.mouseX, state.mouseY, partialTick);
                // Drawn inside the same scaled space as the screen, and after it: the pointer has to
                // sit above the carried stack and the tooltips, never underneath them.
                CursorRenderer.draw(graphics, state.mouseX, state.mouseY);
            } finally {
                graphics.pose().popPose();
            }
            renderStatusBadge(graphics);
            return true;
        } catch (Throwable t) {
            logOnce("render: " + t, t);
            return false;
        } finally {
            if (saved != null) {
                try {
                    PlayerMirror.restore(viewer, saved);
                } catch (Throwable t) {
                    FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] player restore failed", t);
                }
            }
        }
    }

    /** Draws the held-key chips; used both while a GUI is open and in plain first person. */
    public static void renderKeyOverlay(GuiGraphics graphics, int tick, Player camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!PlusConfig.get().recordKeys) {
            return;
        }
        int fade = Math.max(1, PlusConfig.get().keyOverlayFadeTicks);
        int lastHeld = ReplayGuiStore.lastHeldKeysTick(camera.getUUID(), minecraft.level.dimension(), tick, fade);
        if (lastHeld < 0) {
            return;
        }
        KeySnapshot snapshot = ReplayGuiStore.keysAt(camera.getUUID(), minecraft.level.dimension(), lastHeld);
        if (snapshot == null || snapshot.keys().isEmpty()) {
            return;
        }
        int alpha = tick == lastHeld ? 255 : Math.max(0, 255 * (fade - (tick - lastHeld)) / fade);
        KeyOverlay.draw(graphics, snapshot.keys(), alpha);
    }

    /** Always-visible state chip in the top-left corner: {@code FIP: ON} / {@code FIP: OFF}. */
    public static void renderStatusBadge(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean on = enabled && PlusConfig.get().replayGuiEnabled;
        graphics.drawString(minecraft.font, on ? "FIP: ON" : "FIP: OFF", 4, 4,
                on ? 0xFF66FF66 : 0xFFFF6666, true);
    }

    private static void ensureScreen(GuiState state, LocalPlayer viewer, Minecraft minecraft) {
        String key = state.screenClass + "#" + state.sessionStartTick + "#" + state.menuId;
        if (screen != null && key.equals(screenKey)) {
            return;
        }
        ReplayScreenFactory.Built built = ReplayScreenFactory.build(state, viewer);
        screen = built.screen();
        menu = built.menu();
        lastBuildNote = built.note();
        screenKey = key;
        boundSession = state.sessionStartTick;
        if (screen == null) {
            logOnce("no screen: " + state.screenClass + " (" + built.note() + ")", null);
        } else {
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] re-opened {} ({} slot menu) for replay tick {}",
                    screen.getClass().getName(),
                    built.menu() == null ? 0 : built.menu().slots.size(),
                    state.sessionStartTick);
            screen.init(minecraft, state.guiWidth > 0 ? state.guiWidth : 320, state.guiHeight > 0 ? state.guiHeight : 240);
            ReplayScreenFactory.initAuxiliaryComponents(screen);
            lastWidth = screen.width;
            lastHeight = screen.height;
        }
    }

    private static String simpleName(String className) {
        if (className == null) {
            return "?";
        }
        int dot = className.lastIndexOf('.');
        return dot < 0 ? className : className.substring(dot + 1);
    }

    private static Player cameraPlayer(Minecraft minecraft) {
        if (minecraft.getCameraEntity() instanceof Player player) {
            return player;
        }
        return minecraft.player;
    }

    private static void logOnce(String message, Throwable t) {
        if (message.equals(lastLoggedFailure)) {
            return;
        }
        lastLoggedFailure = message;
        FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] " + message, t);
    }

    public static void reset() {
        screen = null;
        menu = null;
        screenKey = "";
        boundSession = -1;
        lastLoggedFailure = null;
    }
}
