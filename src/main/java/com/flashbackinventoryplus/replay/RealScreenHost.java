package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.config.PlusConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * Turns a rebuilt screen into a screen the client really has open.
 *
 * <p>The first attempt only shadowed {@code minecraft.screen} for the duration of the render call.
 * That was not enough: mod animations are almost never driven from inside {@code render}. They are
 * driven from a client-tick callback, from {@code Screen#tick}, or from a handler that simply asks
 * "is there a screen open right now" - and between two frames the answer was still "no". So the
 * screen kept showing its first frame while the vanilla pause menu (a real screen) animated normally.</p>
 *
 * <p>So the field is now left pointing at the rebuilt screen for as long as the recording has it
 * open, and:</p>
 * <ul>
 *   <li>{@code minecraft.screen} is set once, when the recorded screen opens, and cleared when the
 *       recording closes it (or when FIP is switched off).</li>
 *   <li>{@code added()} is called once, at install time.</li>
 *   <li>{@code tick()} is left to vanilla: {@code Minecraft#tick} ticks the current screen, which is
 *       now the rebuilt one. It is only ticked by hand if something else took the field over.</li>
 *   <li>Vanilla's own {@code screen.renderWithTooltip} pass is suppressed for this screen (see
 *       {@code ScreenRenderMixin}): the frame is drawn by FIP inside the HUD pass, with the recorded
 *       cursor position and the recorded GUI scale. Without the suppression vanilla would draw the
 *       same screen a second time, unscaled, under the real pointer.</li>
 * </ul>
 *
 * <p>{@code removed()} and {@code onClose()} are deliberately <b>not</b> called: several screens
 * (the sign editor above all) send packets from {@code onClose}, and a replay has no server. The
 * object is dropped instead.</p>
 */
public final class RealScreenHost {

    /** The rebuilt screen the client currently has open, {@code null} when the recording has none. */
    private static Screen hosted;
    /** What {@code minecraft.screen} held before we installed the rebuilt screen. */
    private static Screen previous;
    /** Last replay tick the hosted screen was ticked by hand (only when vanilla does not tick it). */
    private static int lastHandTick = Integer.MIN_VALUE;
    /** Set once per screen class, so a mod that swaps screens every frame cannot spam the log. */
    private static String lastSwitchNote = "";

    private RealScreenHost() {
    }

    /** True when the given screen is the rebuilt one this class installed. */
    public static boolean owns(Screen screen) {
        return screen != null && screen == hosted;
    }

    /** True when the client has a screen open that we did not install. */
    public static boolean foreignScreenOpen(Minecraft minecraft) {
        return minecraft != null && minecraft.screen != null && minecraft.screen != hosted;
    }

    /**
     * Called every frame before the rebuilt screen is drawn: installs it on the first frame it is
     * seen and keeps the lifecycle moving.
     */
    public static void enter(Minecraft minecraft, Screen screen, int replayTick) {
        if (!PlusConfig.get().realOpenScreens || minecraft == null || screen == null) {
            return;
        }
        if (hosted != screen) {
            // Switching screens has to look like what really happened: the recorded player closed one
            // GUI before the next one opened. Going straight from one hosted screen to another leaves
            // everything that watches setScreen believing a container was still current, and such
            // observers deliberately suppress "container to container" transitions.
            if (hosted != null) {
                close();
            }
            previous = minecraft.screen;
            hosted = screen;
            lastHandTick = Integer.MIN_VALUE;
            install(minecraft, screen);
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] screen opened: {} id={} previous={}",
                    screen.getClass().getName(), System.identityHashCode(screen),
                    previous == null ? "<null>" : previous.getClass().getSimpleName());
        }
        if (minecraft.screen != screen) {
            // Something (a mod, or the player pressing ESC) replaced the field. Do not fight it:
            // report once and tick the rebuilt screen ourselves so the recording still moves.
            if (!owns(minecraft.screen)) {
                String note = minecraft.screen == null ? "<null>" : minecraft.screen.getClass().getName();
                if (!note.equals(lastSwitchNote)) {
                    lastSwitchNote = note;
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] screen replaced during replay: {} (rebuilt screen kept)",
                            note);
                }
                minecraft.screen = screen;
            }
            if (lastHandTick != replayTick) {
                lastHandTick = replayTick;
                try {
                    screen.tick();
                } catch (Throwable t) {
                    logOnce("tick() " + screen.getClass().getName() + ": " + t, t);
                }
            }
        }
    }

    /**
     * Takes over a screen that a mod opened for us.
     *
     * <p>Used when the recorded click is delivered to the previous screen and the mod itself builds
     * the next one: the mod has already called {@code setScreen}, so the field is correct and calling
     * {@code setScreen} again would run {@code removed()}/{@code added()}/{@code init()} a second time
     * over a screen that is already fully built. Only the bookkeeping changes here.</p>
     */
    public static void adopt(Screen screen) {
        if (screen == null) {
            return;
        }
        hosted = screen;
        previous = null;
        lastHandTick = Integer.MIN_VALUE;
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] adopted mod screen: {} id={}",
                screen.getClass().getName(), System.identityHashCode(screen));
    }

    /** Restores {@code minecraft.screen} when the recording closes the screen (or FIP goes off). */
    public static void close() {
        Screen dying = hosted;
        hosted = null;
        previous = null;
        lastHandTick = Integer.MIN_VALUE;
        if (dying == null) {
            return;
        }
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] screen closed: {} id={}",
                dying.getClass().getName(), System.identityHashCode(dying));
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.screen != dying) {
            return;
        }
        // A plain field write would leave every observer of setScreen believing the GUI is still up:
        // the next open would then look like container-to-container and be treated as a no-op
        // transition. So the closing half gets a real transition too - but only when the vanilla
        // path cannot substitute a screen of its own: it builds a DeathScreen for a dead player and a
        // TitleScreen when there is no level, and a replay must never show either.
        boolean safe = minecraft.level != null && minecraft.player != null
                && !minecraft.player.isDeadOrDying();
        if (safe) {
            try {
                minecraft.setScreen(null);
            } catch (Throwable t) {
                logOnce("close setScreen(null): " + t, t);
            }
        } else {
            logOnce("close without transition (viewer dead or level missing)", null);
        }
        if (minecraft.screen != null) {
            Screen substituted = minecraft.screen;
            minecraft.screen = null;
            logOnce("close substituted " + substituted.getClass().getName() + ", cleared", null);
        }
    }

    /** True while {@link #install} is running, so a screen that opens another one from init cannot recurse. */
    private static boolean installing;

    /**
     * Opens the screen through {@code Minecraft.setScreen}, which is the only way mods that hook the
     * opening see anything at all: they mixin that method, start their animation there, and never
     * look at the field afterwards.
     *
     * <p>What vanilla does on that path is accepted as-is (it releases the mouse, drops held keys,
     * calls {@code added()} and {@code init} with the window size, and resets the buffer uploader).
     * The two parts that would hurt a replay are neutralised elsewhere: pausing is answered by
     * {@code ScreenPauseMixin} for screens we own, and vanilla's own render pass for the screen is
     * cancelled by {@code ScreenRenderMixin}.</p>
     */
    private static void install(Minecraft minecraft, Screen screen) {
        if (installing) {
            logOnce("nested setScreen ignored for " + screen.getClass().getName(), null);
            return;
        }
        installing = true;
        try {
            minecraft.setScreen(screen);
        } catch (Throwable t) {
            logOnce("setScreen " + screen.getClass().getName() + ": " + t, t);
            minecraft.screen = screen;
        } finally {
            installing = false;
        }
        if (minecraft.screen != screen) {
            // Something inside added()/init() replaced it again; keep the recorded one.
            minecraft.screen = screen;
        }
    }

    private static void logOnce(String message, Throwable t) {
        if (plusDebug()) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] real screen: {}", message, t);
        } else {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] real screen: {}", message);
        }
    }

    private static boolean plusDebug() {
        try {
            return PlusConfig.get().debugLog;
        } catch (Throwable ignored) {
            return false;
        }
    }
}