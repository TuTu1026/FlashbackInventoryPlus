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
import net.minecraft.network.chat.Component;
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
    /**
     * True while Flashback is rendering video. Cached per tick like the rest: during an export the
     * user is no longer driving the screen, but the exported frames still have to contain the GUI,
     * the cursor and the title.
     */
    private static volatile boolean exporting;
    /** Set once per export run, so the auto-enable below does not fight a manual toggle. */
    private static boolean exportSeen;
    /** True when the current export run is only on because we switched it on. */
    private static boolean autoEnabledByUs;
    /** True while we have written the recorded title into vanilla's {@code Gui} fields. */
    private static boolean titlePushed;

    private static Screen screen;
    private static AbstractContainerMenu menu;
    private static String screenKey = "";

    /**
     * The rebuilt screen the keyboard/mouse mixins may forward events to while the takeover is
     * active. It is never set on {@code minecraft.screen} (that would hand vanilla a screen it does
     * not own), but the rebuilt book/menu arrows still have to answer to the viewer's keys and
     * clicks for page turning and navigation.
     */
    public static Screen replayScreen() {
        return screen;
    }
    private static int boundSession = -1;
    private static int lastWidth;
    private static int lastHeight;
    private static String lastLoggedFailure;
    private static String lastBuildNote = "";
    private static String dollLoggedKey = "";

    /**
     * Set while we drive a rebuilt screen's {@code render} ourselves. The doll repaint is injected
     * into {@code AbstractContainerScreen.render} right after {@code renderBg} - the vanilla doll's
     * own layer - so slot items, labels and tooltips keep drawing over it. The hook only does
     * anything while this is set, which can never be true during normal gameplay.
     */
    private static GuiState paintingState;

    /** The entity the doll borrowed (it had to be un-hidden); restored after the frame is drawn. */
    private static net.minecraft.world.entity.LivingEntity dollUnhidden;

    /** Set while the recorded screen is being drawn, so the per-frame code can log a layout probe. */
    private static String layoutProbeKey = "";

    private ReplayGuiController() {
    }

    /** The single place where replay detection happens; drives everything the renderer reads. */
    public static void refreshReplayState() {
        boolean live = FlashbackBridge.isInReplay();
        replayLive = live;
        replayTickNow = live ? FlashbackBridge.replayTick() : 0;
        boolean exportingNow = live && FlashbackBridge.isExporting();
        exporting = exportingNow;
        // Vanilla gates its whole HUD pass (hotbar, action bar, title...) on options.hideGui. That flag
        // is the first thing to check when a HUD element disappears, so its value is logged whenever it
        // changes instead of guessing from the screen.
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.options != null) {
            boolean hideGui = minecraft.options.hideGui;
            if (lastHideGui == null || lastHideGui != hideGui) {
                lastHideGui = hideGui;
                FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] hideGui={}", hideGui);
            }
        }
        if (!live) {
            observeExport(false);
            restoreVanillaChat();
            clearVanillaHudText();
            clearVanillaTitle();
            return;
        }
        observeExport(exportingNow);
    }

    /** Last logged value of {@code options.hideGui}, so a change is reported once. */
    private static Boolean lastHideGui;

    /**
     * Keeps FIP on for the duration of a video export.
     *
     * <p>The reported workflow was: leave full screen to reach the export button - which means
     * switching FIP off - export, and end up with a video that has no replayed GUI in it at all.
     * So an export run now switches the feature on if it is off, and switches it back off when the
     * export finishes, leaving the viewer exactly where they were.</p>
     */
    private static void observeExport(boolean exportingNow) {
        if (!exportingNow) {
            if (exportSeen && autoEnabledByUs) {
                autoEnabledByUs = false;
                enabled = false;
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] GUI replay switched OFF (was auto-enabled for video export)");
            }
            exportSeen = false;
            return;
        }
        if (exportSeen) {
            return;
        }
        exportSeen = true;
        if (!enabled && PlusConfig.get().exportGuiReplay) {
            enabled = true;
            autoEnabledByUs = true;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] GUI replay auto-enabled for video export");
        }
    }

    public static boolean isReplayLive() {
        return replayLive;
    }

    public static int currentTick() {
        return replayTickNow;
    }

    /** True while Flashback is rendering video out of this replay. */
    public static boolean isExporting() {
        return exporting;
    }

    /** Whether the replayed GUI must be drawn at all (export included). */
    public static boolean isRenderingActive() {
        if (!enabled || !PlusConfig.get().replayGuiEnabled || !replayLive) {
            return false;
        }
        // Any real Minecraft screen gets full control back, unconditionally - the pause menu above
        // all. Without this the player can end up locked into a full-screen replay with no visible
        // cursor and no way to reach the "back to game" button after the window lost focus.
        // The rebuilt screen we installed ourselves does not count as "a screen open": it is the
        // content being replayed.
        return !RealScreenHost.foreignScreenOpen(Minecraft.getInstance());
    }

    /**
     * Whether the rebuilt screen should still receive forwarded keys/clicks. This stays true even
     * during a video export (where input is not locked) so exported frames follow the recorded
     * timeline; the toggle/play-pause and F1 keys are still allowed through by the lock mixins.
     */
    public static boolean isForwardingInput() {
        return enabled && PlusConfig.get().replayGuiEnabled && replayLive
                && !RealScreenHost.foreignScreenOpen(Minecraft.getInstance());
    }

    /**
     * True whenever the feature is on inside a replay <em>and we own the input</em>: input is locked,
     * the real cursor hidden. During a video export the game renders by itself, so we keep drawing
     * but stop swallowing input - otherwise ESC would never reach Flashback, whose "hold ESC for
     * three seconds to cancel the export" depends on it.
     */
    public static boolean isTakeoverActive() {
        return isRenderingActive() && !exporting;
    }

    /**
     * Runs at the head of {@code Gui.render}.
     *
     * <p>Returns {@code true} only for the frames this mod really replaces - a rebuilt screen or the
     * death screen - and the caller then cancels vanilla's HUD pass. For every other frame it returns
     * {@code false} and vanilla draws its own hotbar, hearts, hunger, experience bar and crosshair.
     * The action bar and the title are drawn by {@link #drawRecordedText} instead: at the tail of the
     * pass here, and before the screen when a screen covers the frame.
     */
    public static boolean render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        // Client-local sounds (hurt, death, pickup...) are driven by the replay clock and must play
        // whether or not a rebuilt GUI is on screen, so this runs before the "is FIP on" gate below.
        tickLocalSounds();
        // Export frames may run without the normal client-tick event, so refresh the export flag and
        // the replay clock here as well; without it the exported video would freeze on one GUI frame.
        if (replayLive) {
            try {
                exporting = FlashbackBridge.isExporting();
                if (exporting) {
                    int tick = FlashbackBridge.replayTick();
                    if (tick >= 0) {
                        replayTickNow = tick;
                    }
                }
                observeExport(exporting);
            } catch (Throwable ignored) {
                // Flashback not fully initialised yet: keep the per-tick cached values
            }
        }
        if (!isRenderingActive()) {
            RealScreenHost.close();
            restoreVanillaChat();
            clearVanillaHudText();
            clearVanillaTitle();
            return false;
        }
        if (!exporting) {
            InputLock.frameTouch(minecraft);
        }

        // Plain world view (no GUI open): the recorded camera type still has to follow the recording,
        // not just inside rebuilt screens.
        applyRecordedPerspective(minecraft);

        int screenW = minecraft.getWindow().getGuiScaledWidth();
        int screenH = minecraft.getWindow().getGuiScaledHeight();

        // Chat only: vanilla's own chat layer renders the rebuilt list in its normal place. The action
        // bar and the title cannot be left to that layer (pushing the fields and letting vanilla's
        // layer draw them produced nothing), so they are drawn by drawRecordedText below - still with
        // vanilla's own renderers, just at a point this mod controls.
        pushRecordedChat(minecraft, cameraPlayer(minecraft));

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        // A crash here takes the whole game down mid-replay (the 21:08 NPE did exactly that), so the
        // death path is fenced off like every other render path.
        try {
            if (drawDeathScreen(graphics, partialTick, screenW, screenH)) {
                // A death screen covers everything in vanilla, HUD text included.
                return true;
            }
        } catch (Throwable t) {
            logOnce("death screen: " + t, t);
        }

        // A rebuilt screen covers the HUD, so the title belongs *under* it (screenshot 107): draw the
        // text first, then the screen on top.
        if (recordedScreenWanted(minecraft)) {
            drawRecordedText(graphics, deltaTracker);
            if (drawRecordedGui(graphics, partialTick, screenW, screenH)) {
                return true;
            }
        }
        // Nothing to replace: hand the frame back to vanilla, so the replay and the exported video show
        // vanilla's own hotbar, hearts, hunger, experience bar and crosshair. The action bar and title
        // for these frames are drawn from the tail of Gui.render (see drawRecordedText).
        return false;
    }

    /** True when the recording has a screen open at this tick, i.e. a rebuilt screen is coming. */
    private static boolean recordedScreenWanted(Minecraft minecraft) {
        if (minecraft.level == null) {
            return false;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return false;
        }
        GuiState state = ReplayGuiStore.guiAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        return state != null && state.open;
    }

    /**
     * Vanilla clears the depth buffer right after the HUD pass and only then renders screens; the
     * rebuilt screens are drawn *inside* the HUD pass, so without this the buffer still holds the
     * level's depth and the 3D contents of a screen (item icons, the paper doll) get depth-rejected
     * behind the backdrop.
     *
     * <p>Called only on the frames that actually draw a replacement screen. The pass that vanilla
     * renders by itself is left untouched - clearing under it would be changing something that was
     * never broken.
     */
    private static void clearDepthForScreen() {
        try {
            com.mojang.blaze3d.systems.RenderSystem.clear(
                    org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            com.mojang.blaze3d.systems.RenderSystem.enableDepthTest();
        } catch (Throwable ignored) {
            // headless / no GL context - nothing to fix here
        }
    }

    /** The rebuilt screen itself plus the recorded pointer; {@code false} when nothing was drawn. */
    private static boolean drawRecordedGui(GuiGraphics graphics, float partialTick, int screenW, int screenH) {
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
            // Recorded GUI closed: drop any rebuilt screen so it does not linger into the next frame.
            if (screen != null) {
                screen = null;
                menu = null;
                screenKey = "";
            }
            RealScreenHost.close();
            return false;
        }

        int[] mouse = recordedMouse(camera, tick, partialTick, state);
        int mouseX = mouse[0];
        int mouseY = mouse[1];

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
                ReplayScreenFactory.initAuxiliaryComponents(screen, state);
                lastWidth = recordedW;
                lastHeight = recordedH;
            }

            // Keep the rebuilt menu in sync with the current frame (items can change every tick).
            if (menu != null) {
                ReplayScreenFactory.applySlots(menu, state);
                // Progress / lock bits ride the integer data slots; they have to be pushed every
                // frame, not only when the screen was first built (furnace flame, brewing progress,
                // crafter lock mask...).
                ReplayScreenFactory.applyData(menu, state);
                // A recorded drag-split sweep is replayed slot by slot; see animateDragSplit.
                animateDragSplit(menu, state);
                // Stonecutter synthetic recipe results arrive in a later frame than the screen
                // opens; re-apply them every frame so the middle column fills once the recorded
                // input produced recipes.
                if (menu instanceof net.minecraft.world.inventory.StonecutterMenu sc) {
                    ReplayScreenFactory.applyStonecutterRecipes(sc, state);
                }
                // Broadcast the sync so screens recompute derived state that listens on slot changes:
                // the stonecutter recipe list and the smithing armor-stand preview both live there.
                // The container argument must be a real one: the stonecutter reads its input slot
                // from it when rebuilding the recipe list, and a null here throws inside setupRecipeList.
                try {
                    net.minecraft.world.Container backing = menu.slots.isEmpty()
                            ? null : menu.slots.get(0).container;
                    menu.slotsChanged(backing);
                } catch (Throwable ignored) {
                    // a menu that refuses the broadcast still keeps its recorded slots
                }
            }
            replaySounds(camera, tick);
            ReplayScreenFactory.applyFields(screen, menu, state);
            ReplayScreenFactory.syncBookView(screen, state);
            ReplayScreenFactory.refreshRecipeBook(screen, state);
            ReplayScreenFactory.decorateIfLectern(screen, state);
            refreshTextFieldScreen(screen, minecraft, recordedW, recordedH, menu, state);
            logDollDiagnostics(screen, viewer, state);

            // Dim the scene behind the recorded GUI only when the original was a container screen.
            // Vanilla doesn't dim for chat / sign / book / options screens - those bring their own
            // translucent backdrop - so dimming them here made the whole world go black.
            clearDepthForScreen();
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen) {
                graphics.fill(0, 0, screenW, screenH, 0xB3000000);
            }
            logLayoutProbe(screen, state, recordedW, recordedH, currentW, currentH, scale);
            // Hand the screen a real lifecycle for the duration of this frame: added() once, tick()
            // once per replay tick, and minecraft.screen pointed at it while it renders. Without this
            // a mod screen only ever shows its frozen first frame - open animations and anything that
            // guards on "am I the current screen" never run.
            RealScreenHost.enter(minecraft, screen, tick);
            graphics.pose().pushPose();
            try {
                if (scale != 1.0d) {
                    graphics.pose().scale((float) scale, (float) scale, 1.0f);
                }
                // The doll is painted from a hook right after renderBg (see paintRecordedDoll), i.e.
                // on the vanilla doll's own layer: slot items, labels and the hovered item's tooltip
                // are drawn after it and therefore stay on top. Painting it after render() would
                // bury the tooltip text underneath the model.
                paintingState = state;
                try {
                    // The vanilla entry point, not render(): animation mods inject here, so this is
                    // the only call that makes their opening transform actually run.
                    screen.renderWithTooltip(graphics, mouseX, mouseY, partialTick);
                } finally {
                    paintingState = null;
                }
                // Drawn inside the same scaled space as the screen, and after it: the pointer has to
                // sit above the carried stack and the tooltips, never underneath them.
                CursorRenderer.draw(graphics, mouseX, mouseY);
            } finally {
                restoreDollVisibility();
                graphics.pose().popPose();
            }
            // The corner chip is drawn by GuiMixin after this method returns: a cancelled HUD pass
            // never reaches its TAIL hook, so drawing it here as well would print it twice.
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

    /**
     * Text editors cache their visible text in helper objects created inside {@code init}:
     * {@code BookEditScreen} wraps the current page into {@code pageEdit}/{@code displayCache},
     * {@code AbstractSignEditScreen} builds its {@code signField} from {@code messages[line]}.
     * Setting the captured {@code pages}/{@code messages} afterwards therefore changes nothing on
     * screen until the screen is re-initialised. Re-running {@code init} every frame makes the
     * replayed editor follow the recorded text keystroke by keystroke instead of in keyframe jumps.
     */
    private static void refreshTextFieldScreen(Screen screen, Minecraft minecraft, int width, int height,
                                               AbstractContainerMenu menu, GuiState state) {
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.BookEditScreen)
                && !(screen instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen)) {
            return;
        }
        try {
            screen.init(minecraft, width, height);
            // init() resets the cursor/line/page fields to their defaults; put the recorded ones back.
            ReplayScreenFactory.applyFields(screen, menu, state);
            placeCaretAtEnd(screen);
        } catch (Throwable t) {
            logOnce("text screen refresh: " + t, t);
        }
    }

    /**
     * {@code init()} builds brand-new {@code TextFieldHelper}s whose caret sits at index 0, so after
     * the per-frame rebuild the replayed caret stayed at the start of the line while the text kept
     * growing. Place every helper of the screen at the end of its own text - the page helper gets the
     * page, the title helper gets the title, and only the active one is ever drawn.
     *
     * <p>Found by <em>type</em>, never by name: in production the fields carry intermediary names
     * ({@code field_xxxx}), so a Mojang-name lookup silently returns nothing.</p>
     */
    private static void placeCaretAtEnd(Screen screen) {
        for (java.lang.reflect.Field field : com.flashbackinventoryplus.util.Reflect.instanceFields(screen.getClass())) {
            if (field.getType() != net.minecraft.client.gui.font.TextFieldHelper.class) {
                continue;
            }
            Object helper = com.flashbackinventoryplus.util.Reflect.get(screen, field);
            if (helper instanceof net.minecraft.client.gui.font.TextFieldHelper text) {
                try {
                    text.setCursorToEnd();
                } catch (Throwable ignored) {
                    // caret stays where vanilla put it
                }
            }
        }
    }

    /**
     * Cursor position for this frame: the 60 Hz trace when the recording has one, otherwise the
     * single position stored in the GUI frame (recordings made before cursor traces existed).
     * Returns {@code null} when neither is available.
     */
    private static int[] recordedMouse(Player camera, int tick, float partialTick, GuiState state) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level != null) {
            float[] trace = new float[2];
            if (ReplayGuiStore.mouseAt(camera.getUUID(), minecraft.level.dimension(), tick, partialTick, trace)) {
                return new int[]{(int) trace[0], (int) trace[1]};
            }
        }
        return state == null ? null : new int[]{state.mouseX, state.mouseY};
    }

    /**
     * Death screen. The recorded player state carries health, so the replay knows exactly when the
     * recorded player died - vanilla's {@code DeathScreen} never appears on its own here, because the
     * viewer rides along as a living spectator stand-in. Drawn instead of any recorded GUI, which is
     * what the original would have shown too.
     */
    private static boolean drawDeathScreen(GuiGraphics graphics, float partialTick, int screenW, int screenH) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return false;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return false;
        }
        com.flashbackinventoryplus.data.DeathInfo death = ReplayGuiStore.deathAt(
                camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        PlayerState state = ReplayGuiStore.playerStateAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        GuiState gui = ReplayGuiStore.guiAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        // Two independent witnesses that a death screen was up: the recorded GUI itself (the exact
        // screen class, tick by tick) and the recorded health. The GUI is the stronger one - it also
        // tells us when the player already respawned - so it can carry the screen on its own.
        boolean recordedDeathScreen = gui != null && gui.open && isDeathScreenClass(gui.screenClass);
        boolean healthDead = state != null && state.health() <= 0.0f;
        if (!recordedDeathScreen && !healthDead) {
            return false;
        }
        String message;
        boolean hardcore = false;
        if (death != null) {
            message = death.message();
            hardcore = death.hardcore();
        } else {
            // Older recordings carry no death record: the generic line at least names the player.
            message = net.minecraft.network.chat.Component
                    .translatable("death.attack.generic", camera.getDisplayName()).getString();
        }
        // Never print the screen's own title as the cause. An earlier build rebuilt the recorded
        // DeathScreen generically and handed it the captured screen *title* ("You died!") as the
        // constructor argument, which put that line straight under the title; old files can still
        // carry it, so it is filtered here as well.
        if (message == null || message.isEmpty()
                || message.equals(net.minecraft.network.chat.Component.translatable("deathScreen.title").getString())
                || message.equals(net.minecraft.network.chat.Component
                        .translatable("deathScreen.title.hardcore").getString())) {
            message = net.minecraft.network.chat.Component
                    .translatable("death.attack.generic", camera.getDisplayName()).getString();
        }
        int[] mouse = recordedMouse(camera, replayTickNow, partialTick, gui);
        ReplayDeathScreen screen = ReplayDeathScreen.get(
                Component.literal(message == null || message.isEmpty() ? "?" : message), hardcore, screenW, screenH);
        clearDepthForScreen();
        graphics.pose().pushPose();
        try {
            screen.renderWithCursor(graphics, mouse == null ? -1 : mouse[0], mouse == null ? -1 : mouse[1], partialTick);
        } finally {
            graphics.pose().popPose();
        }
        return true;
    }

    /**
     * Decides who owns the camera this frame: the {@code Perspective} track when it has a node at or
     * before the playhead, the recorded F5 nodes otherwise.
     *
     * <p>The track is read from Flashback's editor state every frame instead of trusting "a keyframe
     * change was applied recently". That removes the one second of staleness the old design had, and
     * makes seeking exact: at tick 0 with the first node at p &gt; 0 the track answers "nothing", so
     * [0, p) plays back with the recorded nodes, exactly as asked.</p>
     */
    private static void applyRecordedPerspective(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        // Before a recorded player is spectated the camera is the editor's own free flight camera, and
        // the rebuilt-GUI takeover cannot run either (the badge says "select a player to spectate").
        // Touching the camera here would fight the editor's own per-frame camera and make the view
        // alternate between two positions.
        if (!exporting && !hasSpectatorPlayer(minecraft)) {
            return;
        }
        // Single owner: Flashback's own keyframe pass decides whether a Perspective node covers the
        // playhead, because only that pass knows the timeline's real time base. Reading the track a
        // second time from here disagreed with it once per frame and made the camera flip between
        // shoulder and the recorded F5 value sixty times a second.
        int fromTrack = com.flashbackinventoryplus.keyframe.PerspectiveMode.override();
        if (fromTrack != com.flashbackinventoryplus.keyframe.PerspectiveMode.NONE) {
            if (!com.flashbackinventoryplus.keyframe.PerspectiveMode.trackWriteStale()) {
                com.flashbackinventoryplus.keyframe.PerspectiveMode.apply(minecraft, fromTrack);
                return;
            }
            // The track is gone (deleted, disabled, project closed): hand the camera back.
            com.flashbackinventoryplus.keyframe.PerspectiveMode.clearOverride();
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return;
        }
        // No keyframe owns the camera, but the recording carries a shoulder camera trace for this
        // tick: show it in the shoulder perspective and let the camera hook put the exact recorded
        // pose back. The trace already contains the finished camera, so no offset is applied twice.
        if (shoulderCameraActive()) {
            com.flashbackinventoryplus.keyframe.PerspectiveMode.apply(
                    minecraft, com.flashbackinventoryplus.keyframe.PerspectiveMode.SHOULDER);
            return;
        }
        PlayerState state = ReplayGuiStore.playerStateAt(
                camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        PlayerMirror.applyPerspectiveOnly(minecraft.player, state);
    }

    /**
     * True when the recorded shoulder camera trace owns the view on this tick: replay is live, no
     * Perspective keyframe governs the playhead, and the recording really has samples for this tick.
     *
     * <p>Cheap enough for the per-frame callers (the camera hook and the player mirror), and it is the
     * single answer both use, so they can never disagree about who owns the camera.</p>
     */
    public static boolean shoulderCameraActive() {
        try {
            if (!isRenderingActive()) {
                return false;
            }
            if (com.flashbackinventoryplus.keyframe.PerspectiveMode.hasOverride()) {
                return false;
            }
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || minecraft.player == null) {
                return false;
            }
            Player target = cameraPlayer(minecraft);
            return target != null && ReplayGuiStore.hasCameraAt(
                    target.getUUID(), minecraft.level.dimension(), replayTickNow);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Puts the recorded shoulder camera pose back, called from {@code Camera.setup} before the view
     * matrix is built.
     *
     * <p>A Perspective keyframe always wins: if one owns the playhead, the recorded trace is ignored
     * entirely and the camera goes through the existing keyframe path. Seeking to a tick the
     * recording has no trace for (the shoulder view was off while recording) also falls back, so a
     * trace can never freeze onto a first-person section.</p>
     */
    public static void applyShoulderCamera(net.minecraft.client.Camera camera, float partialTick) {
        if (camera == null || !shoulderCameraActive()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Player target = cameraPlayer(minecraft);
        if (target == null) {
            return;
        }
        double[] pose = new double[com.flashbackinventoryplus.record.CameraSampler.FIELDS];
        if (!ReplayGuiStore.cameraAt(target.getUUID(), minecraft.level.dimension(),
                replayTickNow, partialTick, pose)) {
            return;
        }
        try {
            com.flashbackinventoryplus.mixin.CameraInvoker invoker =
                    (com.flashbackinventoryplus.mixin.CameraInvoker) camera;
            invoker.flashbackinventoryplus$setRotation((float) pose[3], (float) pose[4]);
            invoker.flashbackinventoryplus$setPosition(pose[0], pose[1], pose[2]);
            if (PlusConfig.get().debugLog && replayTickNow % 40 == 0) {
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] shoulder camera: tick={} pose=({}, {}, {}) yaw={} pitch={}",
                        replayTickNow, String.format(java.util.Locale.ROOT, "%.2f", pose[0]),
                        String.format(java.util.Locale.ROOT, "%.2f", pose[1]),
                        String.format(java.util.Locale.ROOT, "%.2f", pose[2]),
                        String.format(java.util.Locale.ROOT, "%.1f", pose[3]),
                        String.format(java.util.Locale.ROOT, "%.1f", pose[4]));
            }
        } catch (Throwable t) {
            logOnce("shoulder camera: " + t, t);
        }
    }

    /** Plays the UI sounds recorded on this exact tick (button clicks...), once each. */
    private static int lastSoundTick = Integer.MIN_VALUE;

    /**
     * World / block / entity / ambient sources that Flashback replays natively. They must never be
     * played through FIP's own channel: doing so doubles the layer and, because FIP plays them as
     * non-positional UI instances, a dispenser/step sound ends up sounding like a button click.
     */
    private static final java.util.Set<String> WORLD_SOUND_PREFIXES = java.util.Set.of(
            "minecraft:block.", "minecraft:entity.", "minecraft:ambient.",
            "minecraft:step.", "minecraft:music.", "minecraft:weather.");

    private static void replaySounds(Player camera, int tick) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || tick == lastSoundTick) {
            return;
        }
        lastSoundTick = tick;
        java.util.List<com.flashbackinventoryplus.data.SoundData> sounds =
                ReplayGuiStore.soundsAt(camera.getUUID(), minecraft.level.dimension(), tick);
        if (!sounds.isEmpty()) {
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] replay sounds at tick {}: {}",
                    tick, sounds.size());
        }
        for (com.flashbackinventoryplus.data.SoundData sound : sounds) {
            try {
                if (isWorldSound(sound.location())) {
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] replay sound: dropped world source {}", sound.location());
                    continue;
                }
                net.minecraft.client.resources.sounds.SimpleSoundInstance instance;
                if (isBookPageTurn(sound.location())) {
                    // Keep the vanilla page-turn clip: the rebuilt book never fires playDownSound on
                    // its own, but the recorded turn still wants the original BOOK_PAGE_TURN sound,
                    // not the bundled button click.
                    instance = net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
                            net.minecraft.sounds.SoundEvents.BOOK_PAGE_TURN, sound.volume(), sound.pitch());
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] replay sound: {} -> vanilla page turn vol={} pitch={}",
                            sound.location(), sound.volume(), sound.pitch());
                } else {
                    // Every other recorded UI feedback event plays the bundled custom click clip,
                    // not the original vanilla event: the rebuilt screen never fires playDownSound
                    // itself, and resolving the recorded name could fall back onto a
                    // lever/dispenser/ambient source.
                    instance = bundledClickInstance(sound.volume(), sound.pitch());
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] replay sound: {} -> bundled click vol={} pitch={}",
                            sound.location(), sound.volume(), sound.pitch());
                }
                minecraft.getSoundManager().play(instance);
            } catch (Throwable ignored) {
                // a sound the replay client cannot resolve must not break rendering
            }
        }
    }

    /**
     * Plays the client-local sounds the recording carries for this tick: hurt, death, pickup,
     * level-up, the title chime. They are the family that never travels as a packet, so a replay that
     * restores the packet stream perfectly still has no damage feedback without this channel.
     *
     * <p>Called once per frame from the HUD pass (independent of whether a GUI is open) and driven by
     * the replay tick, so each tick's sounds fire exactly once - paused playback does not repeat them,
     * and seeking back to a tick replays that tick's feedback again.</p>
     */
    private static int lastLocalSoundTick = Integer.MIN_VALUE;
    /**
     * When the replay itself last produced a given local sound. Matching by time rather than by tick
     * on purpose: the packet that drives a replayed damage event is handled during the tick, while the
     * replay clock is only refreshed at its end, so an exact tick match would miss by one.
     */
    private static final java.util.Map<String, Long> VANILLA_LOCAL_AT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long LOCAL_SOUND_DEDUPE_NANOS = 80_000_000L;

    /**
     * Called from the local-sound mixin while a replay runs: the replay produced this sound by itself
     * (a damage event or similar replayed from the packet stream). The recorded copy for the same
     * sound is then skipped, so the fix never doubles a sound that already works.
     */
    public static void noteReplayedLocalSound(String location) {
        if (location == null) {
            return;
        }
        try {
            if (VANILLA_LOCAL_AT.size() > 256) {
                VANILLA_LOCAL_AT.clear();
            }
            VANILLA_LOCAL_AT.put(location, System.nanoTime());
        } catch (Throwable ignored) {
            // a bookkeeping failure must never break the replay
        }
    }

    /** True once if the replay played this very sound a moment ago, so ours would only double it. */
    private static boolean replayAlreadyPlayed(String location) {
        Long at = VANILLA_LOCAL_AT.get(location);
        if (at == null) {
            return false;
        }
        if (System.nanoTime() - at > LOCAL_SOUND_DEDUPE_NANOS) {
            return false;
        }
        VANILLA_LOCAL_AT.remove(location);
        return true;
    }

    public static void tickLocalSounds() {
        if (!replayLive) {
            return;
        }
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null || minecraft.player == null) {
                return;
            }
            int tick = replayTickNow;
            if (tick == lastLocalSoundTick) {
                return;
            }
            lastLocalSoundTick = tick;
            Player target = cameraPlayer(minecraft);
            if (target == null) {
                return;
            }
            java.util.List<com.flashbackinventoryplus.data.LocalSoundData> sounds =
                    ReplayGuiStore.localSoundsAt(target.getUUID(), minecraft.level.dimension(), tick);
            int played = 0;
            int skipped = 0;
            for (com.flashbackinventoryplus.data.LocalSoundData data : sounds) {
                try {
                    if (data.location() == null || data.location().isEmpty()) {
                        continue;
                    }
                    if (replayAlreadyPlayed(data.location())) {
                        skipped++;
                        continue;
                    }
                    net.minecraft.resources.ResourceLocation id =
                            net.minecraft.resources.ResourceLocation.tryParse(data.location());
                    if (id == null) {
                        continue;
                    }
                    net.minecraft.client.resources.sounds.SimpleSoundInstance instance =
                            new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                                    id,
                                    soundSource(data.source()),
                                    data.volume(),
                                    data.pitch(),
                                    net.minecraft.client.resources.sounds.SoundInstance.createUnseededRandom(),
                                    false,
                                    0,
                                    net.minecraft.client.resources.sounds.SoundInstance.Attenuation.LINEAR,
                                    data.x(), data.y(), data.z(),
                                    false);
                    minecraft.getSoundManager().play(instance);
                    played++;
                } catch (Throwable ignored) {
                    // one unresolvable sound must not stop the rest of the tick
                }
            }
            if (played + skipped > 0) {
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] replay local sounds at tick {}: played={} alreadyPlayed={}",
                        tick, played, skipped);
            }
        } catch (Throwable t) {
            logOnce("local sounds: " + t, t);
        }
    }

    /** Ordinal-safe category lookup: an unknown ordinal falls back to the player category. */
    private static net.minecraft.sounds.SoundSource soundSource(int ordinal) {
        net.minecraft.sounds.SoundSource[] values = net.minecraft.sounds.SoundSource.values();
        if (ordinal < 0 || ordinal >= values.length) {
            return net.minecraft.sounds.SoundSource.PLAYERS;
        }
        return values[ordinal];
    }

    /**
     * Plays the bundled custom click clip at the given volume/pitch. Built straight from the clip's
     * ResourceLocation (mirrors vanilla forUI(): MASTER source, relative, NONE attenuation, no delay,
     * non-looping) so no registry entry is required - the SoundManager resolves it via sounds.json.
     */
    private static net.minecraft.client.resources.sounds.SimpleSoundInstance bundledClickInstance(
            float volume, float pitch) {
        return new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                FlashbackInventoryPlus.BUTTON_CLICK,
                net.minecraft.sounds.SoundSource.MASTER,
                volume, pitch,
                net.minecraft.client.resources.sounds.SoundInstance.createUnseededRandom(),
                false, 0,
                net.minecraft.client.resources.sounds.SoundInstance.Attenuation.NONE,
                0.0, 0.0, 0.0, true);
    }

    /**
     * Played when the viewer clicks a rebuilt widget during a replay (intercepted from the widget's
     * own {@code playDownSound}). The rebuilt widgets were never bound to a live sound manager in
     * the vanilla sense, so letting the vanilla button sound fire here risks either doubling the
     * layer or swallowing the click entirely; the FIP clip is the single consistent feedback.
     */
    public static void playReplayClick() {
        try {
            Minecraft.getInstance().getSoundManager().play(bundledClickInstance(1.0f, 1.0f));
        } catch (Throwable ignored) {
            // a sound the replay client cannot resolve must not break the interaction
        }
    }

    /** The recorded book page-turn event, which keeps its vanilla clip instead of the bundled click. */
    private static boolean isBookPageTurn(String location) {
        return location != null && location.equals("minecraft:item.book.page_turn");
    }

    private static boolean isWorldSound(String location) {
        if (location == null) {
            return false;
        }
        for (String prefix : WORLD_SOUND_PREFIXES) {
            if (location.startsWith(prefix)) {
                return true;
            }
        }
        return false;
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

    /**
     * State chip in the top-left corner. Both states are drawn: ON green with the turn-off hint,
     * OFF gray with the turn-on hint. It is suppressed only during a video export so the baked
     * frames stay clean.
     */
    public static void renderStatusBadge(GuiGraphics graphics) {
        // A video export must not have our status chip baked into the frames.
        if (exporting) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        String text;
        int color;
        if (ReplayGuiController.enabled) {
            text = "FIP: ON  Press '`' to turn off";
            color = 0xFF66FF66;
        } else if (!hasSpectatorPlayer(minecraft)) {
            // Replay loaded but no recorded player is being spectated yet: the toggle still works,
            // but the chip tells the viewer to pick a player first instead of the normal turn-on hint.
            text = "FIP: OFF  Please select a player to spectate first.";
            color = 0xFFAAAAAA;
        } else {
            text = "FIP: OFF  Press '`' to turn on";
            color = 0xFFAAAAAA;
        }
        graphics.drawString(minecraft.font, text, 4, 4, color, true);
    }

    /**
     * True when the replay camera currently rides a recorded player; false before one is spectated.
     * Mirrors upstream {@code Flashback.getSpectatingPlayer()}: the camera entity must be a player
     * and must not be the local player (free editor camera rides the local player, so that is not
     * a spectator target).
     */
    public static boolean hasSpectatorPlayer(Minecraft minecraft) {
        Object spectating = FlashbackBridge.spectatingPlayer();
        if (spectating != null) {
            return true;
        }
        if (!FlashbackBridge.available()) {
            Object camera = minecraft.getCameraEntity();
            return camera instanceof Player && camera != minecraft.player;
        }
        return false;
    }

    /**
     * Replays everything vanilla draws <em>above the hotbar</em> except {@code /title}: the action-bar
     * line and the recent-chat stack.
     *
     * <p>Both are pushed back into the live {@code Gui} fields and then drawn by vanilla's own
     * {@code renderOverlayMessage} / {@code renderChat}, so the scale, the rainbow animation, the chat
     * box, the per-line fade and the player's own chat settings all behave exactly as they did while
     * recording. Flashback has no channel for either, so without this an exported video silently loses
     * every "Build height limit is 319"-style hint and all chat.</p>
     */
    private static void pushRecordedChat(Minecraft minecraft, Player camera) {
        if (camera == null || minecraft.gui == null) {
            return;
        }
        com.flashbackinventoryplus.data.HudTextData data = recordedHudText(camera);
        com.flashbackinventoryplus.mixin.GuiTitleAccessor access =
                (com.flashbackinventoryplus.mixin.GuiTitleAccessor) (Object) minecraft.gui;

        // Recent chat. The chat stack is rebuilt from the record every frame instead of appended:
        // seeking back and forth would otherwise pile up duplicates, and a tick with no chat has to
        // end up empty. The player's own messages are saved once so leaving the replay restores them.
        try {
            com.flashbackinventoryplus.mixin.ChatComponentAccessor chat =
                    (com.flashbackinventoryplus.mixin.ChatComponentAccessor) minecraft.gui.getChat();
            java.util.List<net.minecraft.client.GuiMessage> all = chat.flashbackinventoryplus$allMessages();
            if (!chatOverridden) {
                chatOverridden = true;
                savedChat = new java.util.ArrayList<>(all);
            }
            int recordTick = ReplayGuiStore.hudTextRecordTick(
                    camera.getUUID(), minecraft.level.dimension(), replayTickNow);
            // Chat ages are stored relative to the record's own tick; carry them forward to the tick
            // being drawn so a pause or a seek keeps the correct fade.
            int drift = Math.max(0, replayTickNow - recordTick);
            int now = access.flashbackinventoryplus$getTickCount();
            all.clear();
            for (com.flashbackinventoryplus.data.HudTextData.ChatLine line : data.chat()) {
                int age = line.age() + drift;
                if (age > CHAT_LIFETIME) {
                    continue;
                }
                all.add(new net.minecraft.client.GuiMessage(Math.max(0, now - age),
                        Component.literal(line.text()), null, null));
            }
            chat.flashbackinventoryplus$refreshTrimmedMessages();
            // Vanilla's own chat layer draws this list later in the same HUD pass. Nothing is drawn
            // here on purpose: the fade, the background and the line spacing must be vanilla's.
        } catch (Throwable t) {
            logOnce("hud chat: " + t, t);
        }
    }

    /** The recorded HUD text of this tick, never null. */
    private static com.flashbackinventoryplus.data.HudTextData recordedHudText(Player camera) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return com.flashbackinventoryplus.data.HudTextData.EMPTY;
        }
        com.flashbackinventoryplus.data.HudTextData data = ReplayGuiStore.hudTextAt(
                camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        return data == null ? com.flashbackinventoryplus.data.HudTextData.EMPTY : data;
    }

    /**
     * Draws the recorded action bar and title with vanilla's own renderers.
     *
     * <p>They are pushed into {@code Gui}'s fields and drawn through {@code renderOverlayMessage} /
     * {@code renderTitle} - vanilla's own alpha ramp, scale and backdrop. The fields are then cleared
     * again in the same frame, so vanilla's own HUD layers cannot draw the same text a second time:
     * one push, one draw, no imitation.
     *
     * <p>Called from the tail of {@code Gui.render} when the vanilla HUD is in charge, and before the
     * rebuilt screen when that covers the frame (a screen belongs on top of the title in vanilla too).
     */
    public static void drawRecordedText(GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (!isRenderingActive()) {
            // Outside the takeover the HUD belongs to the game: never inject recorded text into it.
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.gui == null || minecraft.level == null) {
            return;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return;
        }
        com.flashbackinventoryplus.mixin.GuiTitleAccessor access =
                (com.flashbackinventoryplus.mixin.GuiTitleAccessor) (Object) minecraft.gui;
        boolean overlay = false;
        boolean title = false;
        try {
            com.flashbackinventoryplus.data.HudTextData text = recordedHudText(camera);
            if (text.overlayVisible()) {
                access.flashbackinventoryplus$setOverlayMessage(Component.literal(text.overlay()));
                access.flashbackinventoryplus$setOverlayMessageTime(text.overlayRemaining());
                access.flashbackinventoryplus$setAnimateOverlayColor(text.overlayAnimate());
                hudTextPushed = true;
                overlay = true;
                logOverlay(text.overlay(), text.overlayRemaining());
            }
            com.flashbackinventoryplus.data.TitleData titleData =
                    ReplayGuiStore.titleAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
            if (titleData != null && titleData.visible()) {
                access.flashbackinventoryplus$setTitle(Component.literal(titleData.title()));
                access.flashbackinventoryplus$setSubtitle(
                        titleData.subtitle().isEmpty() ? null : Component.literal(titleData.subtitle()));
                access.flashbackinventoryplus$setTitleFadeInTime(titleData.fadeIn());
                access.flashbackinventoryplus$setTitleStayTime(titleData.stay());
                access.flashbackinventoryplus$setTitleFadeOutTime(titleData.fadeOut());
                // Vanilla counts the display clock down from fadeIn + stay + fadeOut; the recording
                // stored the remaining ticks, so any seek position reproduces the original fade.
                access.flashbackinventoryplus$setTitleTime(titleData.remaining());
                titlePushed = true;
                title = true;
                logTitle(titleData);
            } else {
                logNoTitle();
            }
            if (overlay) {
                access.flashbackinventoryplus$renderOverlayMessage(graphics, deltaTracker);
            }
            if (title) {
                access.flashbackinventoryplus$renderTitle(graphics, deltaTracker);
            }
        } catch (Throwable t) {
            logOnce("hud text: " + t, t);
        } finally {
            // Hidden again immediately: the push above is for this single draw only.
            clearVanillaHudText();
            clearVanillaTitle();
        }
    }

    /** Last action-bar line logged, so a repeating line does not flood the log. */
    private static String lastOverlayLogged;
    /** Last title line logged. */
    private static String lastTitleLogged;

    private static void logOverlay(String text, int remaining) {
        String key = text + "|" + remaining;
        if (key.equals(lastOverlayLogged)) {
            return;
        }
        lastOverlayLogged = key;
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] action bar: '{}' remaining={}",
                text, remaining);
    }

    private static void logTitle(com.flashbackinventoryplus.data.TitleData data) {
        String key = data.title() + "|" + data.subtitle() + "|" + data.remaining();
        if (key.equals(lastTitleLogged)) {
            return;
        }
        lastTitleLogged = key;
        FlashbackInventoryPlus.LOGGER.info(
                "[FlashbackInventory+] title: '{}' / '{}' remaining={} fade={}/{}/{}",
                data.title(), data.subtitle(), data.remaining(),
                data.fadeIn(), data.stay(), data.fadeOut());
    }

    private static void logNoTitle() {
        if (lastTitleLogged == null) {
            return;
        }
        lastTitleLogged = null;
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] title: none at tick {}", replayTickNow);
    }

    /** Drops the injected action-bar line so it cannot leak into the next frame or into normal play. */
    private static void clearVanillaHudText() {
        if (!hudTextPushed) {
            return;
        }
        hudTextPushed = false;
        try {
            com.flashbackinventoryplus.mixin.GuiTitleAccessor access =
                    (com.flashbackinventoryplus.mixin.GuiTitleAccessor) (Object) Minecraft.getInstance().gui;
            access.flashbackinventoryplus$setOverlayMessageTime(0);
            access.flashbackinventoryplus$setOverlayMessage(Component.empty());
        } catch (Throwable ignored) {
            // no Gui yet (teardown); nothing to clean
        }
    }

    /** True while an action-bar line of our own sits in {@code Gui}'s fields. */
    private static boolean hudTextPushed;

    /** True while the chat list holds recorded lines instead of the player's own. */
    private static boolean chatOverridden;

    /** The player's real chat, kept aside so leaving the replay gets it back. */
    private static java.util.List<net.minecraft.client.GuiMessage> savedChat;

    /** Puts the player's own chat back after a replay replaced it with recorded lines. */
    private static void restoreVanillaChat() {
        if (!chatOverridden) {
            return;
        }
        chatOverridden = false;
        try {
            com.flashbackinventoryplus.mixin.ChatComponentAccessor chat =
                    (com.flashbackinventoryplus.mixin.ChatComponentAccessor) Minecraft.getInstance().gui.getChat();
            java.util.List<net.minecraft.client.GuiMessage> all = chat.flashbackinventoryplus$allMessages();
            all.clear();
            if (savedChat != null) {
                all.addAll(savedChat);
            }
            savedChat = null;
            chat.flashbackinventoryplus$refreshTrimmedMessages();
        } catch (Throwable ignored) {
            // no Gui/chat left (teardown); nothing to restore
        }
    }

    /** Chat lines older than this are already fully faded in vanilla and are skipped. */
    private static final int CHAT_LIFETIME = 200;

    /** Removes the recorded title from vanilla's fields, so it cannot leak into the normal HUD. */
    private static void clearVanillaTitle() {
        if (!titlePushed) {
            return;
        }
        titlePushed = false;
        try {
            com.flashbackinventoryplus.mixin.GuiTitleAccessor access =
                    (com.flashbackinventoryplus.mixin.GuiTitleAccessor) (Object) Minecraft.getInstance().gui;
            access.flashbackinventoryplus$setTitle(null);
            access.flashbackinventoryplus$setSubtitle(null);
            access.flashbackinventoryplus$setTitleTime(0);
        } catch (Throwable ignored) {
            // no Gui yet (teardown); nothing to clean
        }
    }

    /** Parsed form of the sweep string currently being drawn. */
    private static int[] dragAnimationSlots = new int[0];
    private static int dragAnimationType = -1;
    private static int dragAnimationCarried;

    /** Copy of the last live sweep, so the frames after the button came up do not blank out. */
    private static int[] dragHoldSlots = new int[0];
    private static int dragHoldType = -1;
    private static int dragHoldCarried;
    private static int dragHoldTick = Integer.MIN_VALUE;

    /**
     * How long the last live sweep is kept after the button came up. The menu only receives the whole
     * gesture on release and the server answers a tick or two later, so without this the touched slots
     * would flash back to their pre-drag contents for those ticks.
     */
    private static final int DRAG_HOLD_TICKS = 4;

    /** Last sweep string logged, so the diagnostic prints once per distinct sweep instead of per frame. */
    private static String lastDragLive;

    /**
     * Draws the recorded drag-split sweep for this exact tick.
     *
     * <p>The recording carries {@code screen.__dragLive} = {@code type:carried:slot,slot,...} with the
     * slots the cursor had already swept over <em>at that tick</em>, while the button was still down.
     * Vanilla's own gesture is invisible to per-tick slot sampling: the screen holds the touched slots
     * in {@code quickCraftSlots} and forwards the whole gesture to the menu on release, so every
     * sampled frame of the drag still shows the pre-drag contents.</p>
     *
     * <p>That is why the state for "the cursor has reached k slots" is rebuilt here instead of being
     * replayed: the first k touched slots show the share vanilla would put there
     * ({@code carried / k}), everything the cursor has not reached yet keeps the recorded contents.
     * Nothing is animated over several frames and nothing is derived from the finished sweep, so each
     * frame is exact for its tick and the sweep is as immediate as it was in the original session.</p>
     */
    private static void animateDragSplit(net.minecraft.world.inventory.AbstractContainerMenu menu,
                                         GuiState state) {
        com.flashbackinventoryplus.data.FieldEntry entry = state.field("screen.__dragLive");
        String live = entry == null ? null : entry.value();
        boolean fromLive = live != null && !live.isEmpty();
        if (fromLive) {
            if (!live.equals(lastDragLive)) {
                lastDragLive = live;
                logOnce("drag sweep in replay: " + live, null);
            }
            parseDragSweep(live);
            dragHoldSlots = dragAnimationSlots.clone();
            dragHoldType = dragAnimationType;
            dragHoldCarried = dragAnimationCarried;
            dragHoldTick = replayTickNow;
        } else if (dragHoldSlots.length > 0
                && replayTickNow - dragHoldTick >= 0
                && replayTickNow - dragHoldTick <= DRAG_HOLD_TICKS) {
            // The gesture is over but the recorded slots may still be a server round trip behind:
            // keep showing the finished sweep until the recording catches up.
            dragAnimationSlots = dragHoldSlots;
            dragAnimationType = dragHoldType;
            dragAnimationCarried = dragHoldCarried;
        } else {
            dragHoldSlots = new int[0];
            dragAnimationSlots = new int[0];
            return;
        }
        int slotCount = dragAnimationSlots.length;
        if (slotCount <= 0) {
            return;
        }
        int per = dragPlaceCount(dragAnimationType, dragAnimationCarried, slotCount);
        net.minecraft.world.item.ItemStack carried = menu.getCarried();
        if (carried.isEmpty()) {
            carried = state.carried;
        }
        for (int i = 0; i < slotCount; i++) {
            int index = dragAnimationSlots[i];
            if (index < 0 || index >= menu.slots.size()) {
                continue;
            }
            net.minecraft.world.inventory.Slot slot = menu.slots.get(index);
            net.minecraft.world.item.ItemStack stack = slot.getItem();
            int base = stack.isEmpty() ? 0 : stack.getCount();
            if (!fromLive && base >= per) {
                // The recording already carries the final split for this slot; adding again would
                // double it. Only the still-short slots need the held sweep.
                continue;
            }
            if (stack.isEmpty() && carried.isEmpty()) {
                continue;
            }
            net.minecraft.world.item.ItemStack template = stack.isEmpty() ? carried : stack;
            int max = Math.min(template.getMaxStackSize(), slot.getMaxStackSize());
            int target = Math.min(max, base + per);
            if (target <= base) {
                continue;
            }
            slot.set(template.copyWithCount(target));
        }
    }

    /**
     * How much a single touched slot gains, following vanilla's
     * {@code AbstractContainerMenu.getQuickCraftPlaceCount}: 0 = even split, 1 = one item each,
     * 2 = fill up to the stack limit. Unknown types fall back to one item, the most common gesture.
     */
    private static int dragPlaceCount(int type, int carried, int slotCount) {
        int count = switch (type) {
            case 1 -> 1;
            case 2 -> Math.max(1, carried);
            case 0 -> Math.max(1, carried / Math.max(1, slotCount));
            default -> 1;
        };
        return Math.max(1, count);
    }

    /** Parses {@code type:carried:slot,slot,...}; older recordings without the prefix still load. */
    private static void parseDragSweep(String value) {
        String slotPart = value;
        dragAnimationType = -1;
        dragAnimationCarried = 0;
        int firstColon = value.indexOf(':');
        int secondColon = firstColon < 0 ? -1 : value.indexOf(':', firstColon + 1);
        if (firstColon > 0 && secondColon > firstColon) {
            try {
                dragAnimationType = Integer.parseInt(value.substring(0, firstColon).trim());
                dragAnimationCarried = Integer.parseInt(value.substring(firstColon + 1, secondColon).trim());
                slotPart = value.substring(secondColon + 1);
            } catch (NumberFormatException ignored) {
                dragAnimationType = -1;
                dragAnimationCarried = 0;
                slotPart = value;
            }
        }
        dragAnimationSlots = parseDragSlots(slotPart);
    }

    /** Comma separated slot indices; malformed entries are skipped instead of aborting the sweep. */
    private static int[] parseDragSlots(String value) {
        String[] parts = value.split(",");
        int[] parsed = new int[parts.length];
        int count = 0;
        for (String part : parts) {
            try {
                parsed[count++] = Integer.parseInt(part.trim());
            } catch (NumberFormatException ignored) {
                // malformed entry: skip it, the rest of the sweep still animates
            }
        }
        return java.util.Arrays.copyOf(parsed, count);
    }

    private static void ensureScreen(GuiState state, LocalPlayer viewer, Minecraft minecraft) {
        String key = state.screenClass + "#" + state.sessionStartTick + "#" + state.menuId;
        if (screen != null && key.equals(screenKey)) {
            return;
        }
        // A screen we cannot rebuild (pause menu, bed chat, ...) must not be retried on every frame:
        // that flooded the log with hundreds of identical warnings per second.
        if (screen == null && key.equals(screenKey)) {
            return;
        }
        Screen previousScreen = screen;
        ReplayScreenFactory.Built built = ReplayScreenFactory.build(state, viewer);
        screen = built.screen();
        menu = built.menu();
        lastBuildNote = built.note();
        screenKey = key;
        boundSession = state.sessionStartTick;
        if (screen == null) {
            logOnce("no screen: " + state.screenClass + " (" + built.note() + ")", null);
            reproduceByClick(state, previousScreen, minecraft, key);
        } else {
            FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] re-opened {} ({} slot menu) for replay tick {}",
                    screen.getClass().getName(),
                    built.menu() == null ? 0 : built.menu().slots.size(),
                    state.sessionStartTick);
            screen.init(minecraft, state.guiWidth > 0 ? state.guiWidth : 320, state.guiHeight > 0 ? state.guiHeight : 240);
            ReplayScreenFactory.initAuxiliaryComponents(screen, state);
            lastWidth = screen.width;
            lastHeight = screen.height;
        }
    }

    /**
     * Last resort for a screen whose object graph cannot be rebuilt.
     *
     * <p>A screen built from data the client computes on the fly (a recipe page above all) has no
     * recorded fields worth writing: the constructor wants the mod's own managers, and the content is
     * recomputed from them anyway. What was recorded is the click that opened it. So the previous
     * screen - which did rebuild - gets that click delivered to it, the mod builds its own screen, and
     * the result is adopted only if it is the class the recording says it should be.</p>
     *
     * <p>A click that lands on a container slot is never delivered: slot clicks mutate the menu, and a
     * replay must not invent an inventory change. Anything that cannot be measured (a screen that does
     * not follow the vanilla slot layout) is treated as unsafe and skipped.</p>
     */
    private static boolean reproduceByClick(GuiState state, Screen previousScreen, Minecraft minecraft,
                                            String key) {
        String target = simpleName(state.screenClass);
        if (previousScreen == null || minecraft == null) {
            logOnce("click fallback: no previous screen for " + target, null);
            return false;
        }
        com.flashbackinventoryplus.data.FieldEntry entry = state.fields.get("screen.__click");
        if (entry == null || entry.value() == null) {
            logOnce("click fallback: no click recorded for " + target + " (previous "
                    + previousScreen.getClass().getSimpleName() + ")", null);
            return false;
        }
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] click fallback: raw={} target={} previous={} sessionTick={}",
                entry.value(), state.screenClass, previousScreen.getClass().getName(),
                state.sessionStartTick);
        String[] parts = entry.value().split("\\|");
        if (parts.length < 5) {
            logOnce("click fallback: malformed click " + entry.value() + " for " + target, null);
            return false;
        }
        int clickTick;
        int clickX;
        int clickY;
        int clickButton;
        try {
            clickTick = Integer.parseInt(parts[0]);
            clickX = Integer.parseInt(parts[2]);
            clickY = Integer.parseInt(parts[3]);
            clickButton = Integer.parseInt(parts[4]);
        } catch (NumberFormatException e) {
            logOnce("click fallback: unparsable click " + entry.value() + " for " + target, null);
            return false;
        }
        String clickClass = parts[1];
        String previousClass = previousScreen.getClass().getName();
        if (!clickClass.equals(previousClass)) {
            logOnce("click fallback: click was on " + clickClass + ", previous screen is "
                    + previousClass + " (" + target + ")", null);
            return false;
        }
        // A click from a different moment is not the cause of this screen.
        if (clickTick > state.sessionStartTick + 5 || clickTick < state.sessionStartTick - 40) {
            logOnce("click fallback: click tick " + clickTick + " does not match session "
                    + state.sessionStartTick + " (" + target + ")", null);
            return false;
        }
        if (previousScreen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container
                && clicksSlot(container, clickX, clickY)) {
            logOnce("click fallback: " + clickX + "," + clickY + " is on a slot of "
                    + previousClass + ", not delivered (" + target + ")", null);
            return false;
        }
        if (minecraft.screen != previousScreen) {
            logOnce("click fallback: minecraft.screen is "
                    + (minecraft.screen == null ? "<null>" : minecraft.screen.getClass().getName())
                    + ", not the previous screen, delivering anyway (" + target + ")", null);
        }
        // A click is only meaningful together with where the pointer was: widgets and mod overlays
        // track hover on move, and several handlers check "is the mouse over me" before acting.
        try {
            previousScreen.mouseMoved(clickX, clickY);
        } catch (Throwable ignored) {
            // a screen that rejects the move must not stop the click
        }
        boolean handled;
        try {
            handled = previousScreen.mouseClicked(clickX, clickY, clickButton);
        } catch (Throwable t) {
            logOnce("click fallback: " + previousClass + " threw on click " + t, t);
            return false;
        }
        Screen opened = minecraft.screen;
        if (opened == null || opened == previousScreen) {
            logOnce("click fallback: click at " + clickX + "," + clickY + " on " + previousClass
                    + " opened nothing (handled=" + handled + ", " + target + ", widgets="
                    + describeChildren(previousScreen) + ")", null);
            return false;
        }
        if (!opened.getClass().getName().equals(state.screenClass)) {
            logOnce("click fallback: click opened " + opened.getClass().getName()
                    + ", expected " + state.screenClass, null);
            return false;
        }
        screen = opened;
        menu = null;
        screenKey = key;
        boundSession = state.sessionStartTick;
        RealScreenHost.adopt(opened);
        FlashbackInventoryPlus.LOGGER.info(
                "[FlashbackInventory+] reproduced {} from the recorded click at tick {}",
                state.screenClass, clickTick);
        return true;
    }

    /**
     * Lists the widgets a screen actually has, so a click that opened nothing can be explained:
     * a mod that never added its buttons to the rebuilt screen looks exactly like a click that missed.
     */
    private static String describeChildren(Screen screen) {
        try {
            java.util.List<? extends net.minecraft.client.gui.components.events.GuiEventListener> children =
                    screen.children();
            StringBuilder sb = new StringBuilder();
            sb.append(children.size());
            int shown = 0;
            for (net.minecraft.client.gui.components.events.GuiEventListener child : children) {
                if (shown++ >= 12) {
                    sb.append(", ...");
                    break;
                }
                sb.append(", ").append(child.getClass().getSimpleName());
            }
            return sb.toString();
        } catch (Throwable t) {
            return "<unavailable>";
        }
    }

    /** True when the point sits on a slot of the vanilla 18x18 grid, or the layout is unknown. */
    private static boolean clicksSlot(net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container,
                                      int x, int y) {
        try {
            com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor accessor =
                    (com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) container;
            int left = accessor.flashbackinventoryplus$leftPos();
            int top = accessor.flashbackinventoryplus$topPos();
            for (net.minecraft.world.inventory.Slot slot : container.getMenu().slots) {
                if (!slot.isActive()) {
                    continue;
                }
                int sx = left + slot.x;
                int sy = top + slot.y;
                if (x >= sx - 1 && x < sx + 17 && y >= sy - 1 && y < sy + 17) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            // A screen that does not follow the vanilla layout cannot be judged safe.
            return true;
        }
    }

    /**
     * One-shot diagnostic for the paper doll. {@code InventoryScreen} paints the doll through
     * {@code renderEntityInInventoryFollowsMouse}, i.e. it renders the <em>local player entity</em>
     * with that entity's own skin texture. In a replay Flashback re-skins every player from data
     * stored in the recording, so if that skin is missing the model is drawn with a black texture -
     * which looks exactly like "that corner is dead". This line names the skin so the next step is
     * decided from evidence instead of guesswork.
     */
    private static void logDollDiagnostics(net.minecraft.client.gui.screens.Screen screen,
                                           LocalPlayer viewer, GuiState state) {
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen)) {
            return;
        }
        String key = state.screenClass + "#" + state.sessionStartTick;
        if (key.equals(dollLoggedKey)) {
            return;
        }
        dollLoggedKey = key;
        try {
            net.minecraft.client.resources.PlayerSkin skin = viewer.getSkin();
            net.minecraft.resources.ResourceLocation texture = skin.texture();
            boolean present = Minecraft.getInstance().getTextureManager().getTexture(texture, null) != null;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] doll: viewer={} spectator={} invisible={} skin={} textureLoaded={}"
                            + " mouse=({}, {})",
                    viewer.getClass().getSimpleName(), viewer.isSpectator(), viewer.isInvisible(),
                    texture, present, state.mouseX, state.mouseY);
            // The entity the doll is actually drawn with is the recorded player, not the viewer; a
            // black or missing model is decided by *that* entity, so name it too.
            net.minecraft.world.entity.LivingEntity doll = dollEntity();
            if (doll != null) {
                String skinName = "?";
                boolean skinPresent = false;
                String textureName = "?";
                if (doll instanceof net.minecraft.client.player.AbstractClientPlayer player) {
                    net.minecraft.resources.ResourceLocation textureId = player.getSkin().texture();
                    textureName = String.valueOf(textureId);
                    skinPresent = Minecraft.getInstance().getTextureManager().getTexture(textureId, null) != null;
                    skinName = String.valueOf(player.getSkin().model());
                }
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] doll entity={} recorded={} invisible={} spectator={}"
                                + " skin={} texture={} textureLoaded={} type={}",
                        doll.getClass().getSimpleName(), doll != viewer, doll.isInvisible(),
                        doll.isSpectator(), skinName, textureName, skinPresent,
                        net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(doll.getType()));
            }
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] doll diagnostics failed", t);
        }
    }

    /**
     * One line per rebuilt screen that says how the recorded coordinate space was mapped onto the
     * window: recorded GUI size, current GUI size and the resulting scale. Everything 2D is drawn in
     * the recorded space and then scaled by this factor, so a 4K export of a 1080p recording runs with
     * a factor of 2 - and anything that ends up the wrong size or in the wrong corner can be compared
     * against these three numbers instead of guessed at.
     */
    private static void logLayoutProbe(net.minecraft.client.gui.screens.Screen screen, GuiState state,
                                       int recordedW, int recordedH, int currentW, int currentH, double scale) {
        String key = state.screenClass + "#" + state.sessionStartTick + "@" + recordedW + "x" + recordedH
                + "->" + currentW + "x" + currentH;
        if (key.equals(layoutProbeKey)) {
            return;
        }
        layoutProbeKey = key;
        try {
            int leftPos = -1;
            int topPos = -1;
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container) {
                leftPos = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) container)
                        .flashbackinventoryplus$leftPos();
                topPos = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) container)
                        .flashbackinventoryplus$topPos();
            }
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] layout: screen={} recorded={}x{} current={}x{} scale={}"
                            + " leftPos={} topPos={}",
                    simpleName(state.screenClass), recordedW, recordedH, currentW, currentH,
                    String.format(java.util.Locale.ROOT, "%.3f", scale), leftPos, topPos);
        } catch (Throwable t) {
            logOnce("layout probe: " + t, t);
        }
    }

    /**
     * The entity the paper doll should be drawn with: the <em>recorded</em> player, not the viewer.
     *
     * <p>Vanilla {@code InventoryScreen.renderBg} ends with
     * {@code renderEntityInInventoryFollowsMouse(..., this.minecraft.player)}. In a replay
     * {@code minecraft.player} is the flight-control stand-in the viewer rides along in, so the doll
     * came out with the stand-in's (often texture-less) appearance. The recorded player entity lives
     * in the replay level and carries the skin stored in the recording.</p>
     *
     * <p>Called from a {@code @Redirect} on that single vanilla call, so exactly one model is drawn
     * per frame. The previous version painted a second doll at the tail of {@code renderBg}: two
     * overlapping models with different head rotations - harmless with the vanilla renderer, but
     * Entity Model Features made the second head visible, which is the "head twitching left and
     * right" that only appeared with that mod installed.</p>
     *
     * @param fallback the entity vanilla was about to draw; used when nothing recorded is available
     */
    public static net.minecraft.world.entity.LivingEntity recordedDoll(
            net.minecraft.world.entity.LivingEntity fallback) {
        try {
            net.minecraft.world.entity.LivingEntity doll = dollEntity();
            if (doll == null) {
                return fallback;
            }
            // A replay viewer is a flying spectator stand-in, and Flashback also keeps the recorded
            // player invisible while it is "not really there". Vanilla's doll renderer honours that
            // flag, so the doll came out as nothing at all - that is the "paper doll is not visible"
            // half of the report. Hide nothing while drawing it, then put the flag back.
            if (doll.isInvisible()) {
                doll.setInvisible(false);
                if (dollUnhidden != doll) {
                    if (dollUnhidden != null) {
                        restoreDollVisibility();
                    }
                    dollUnhidden = doll;
                }
            }
            return doll;
        } catch (Throwable t) {
            logOnce("doll entity: " + t, t);
            return fallback;
        }
    }

    /**
     * Draws the paper doll through vanilla's own helper, but with the animation anchors prepared.
     *
     * <p>Vanilla sets the doll's angles to follow the mouse and then restores them, so a renderer
     * that reads only {@code yRot}/{@code yHeadRot} (the vanilla player renderer) looks fine. Entity
     * Model Features does not: it interpolates body and head yaw between the {@code ...O} anchor of
     * the previous frame and the current value using the partial tick. Vanilla restores
     * {@code yBodyRot}, {@code yRot} and the head angles but never touches
     * {@code yBodyRotO}/{@code yRotO}/{@code xRotO}, so those three kept the <em>recorded</em> values
     * while the current values jumped to "facing the mouse" - every frame EMF blended between two
     * completely different yaws and the head visibly twitched left and right. With the vanilla
     * renderer nothing reads those fields, which is why the bug only appeared with the model mod.</p>
     *
     * <p>So: write all eight rotation fields as one consistent set before the call (anchor == current,
     * nothing to interpolate) and put the originals back afterwards, because vanilla only restores
     * the five fields it knows about and the doll entity is also the world entity of the recording.</p>
     */
    public static void renderDollAt(GuiGraphics graphics, int x0, int y0, int x1, int y1, int size,
                                    float yOffset, float mouseX, float mouseY,
                                    net.minecraft.world.entity.LivingEntity doll) {
        if (doll == null) {
            return;
        }
        float savedBodyRot = doll.yBodyRot;
        float savedBodyRotO = doll.yBodyRotO;
        float savedHeadRot = doll.yHeadRot;
        float savedHeadRotO = doll.yHeadRotO;
        float savedYRot = doll.getYRot();
        float savedYRotO = doll.yRotO;
        float savedXRot = doll.getXRot();
        float savedXRotO = doll.xRotO;
        try {
            float centerX = (x0 + x1) / 2.0f;
            float centerY = (y0 + y1) / 2.0f;
            float angleX = (float) Math.atan((centerX - mouseX) / 40.0f);
            float angleY = (float) Math.atan((centerY - mouseY) / 40.0f);
            float bodyRot = 180.0f + angleX * 20.0f;
            float yRot = 180.0f + angleX * 40.0f;
            float xRot = -angleY * 20.0f;
            doll.yBodyRot = bodyRot;
            doll.yBodyRotO = bodyRot;
            doll.setYRot(yRot);
            doll.yRotO = yRot;
            doll.setXRot(xRot);
            doll.xRotO = xRot;
            doll.yHeadRot = yRot;
            doll.yHeadRotO = yRot;
            net.minecraft.client.gui.screens.inventory.InventoryScreen.renderEntityInInventoryFollowsMouse(
                    graphics, x0, y0, x1, y1, size, yOffset, mouseX, mouseY, doll);
        } catch (Throwable t) {
            logOnce("doll render: " + t, t);
        } finally {
            doll.yBodyRot = savedBodyRot;
            doll.yBodyRotO = savedBodyRotO;
            doll.yHeadRot = savedHeadRot;
            doll.yHeadRotO = savedHeadRotO;
            doll.setYRot(savedYRot);
            doll.yRotO = savedYRotO;
            doll.setXRot(savedXRot);
            doll.xRotO = savedXRotO;
        }
    }

    /** Puts the invisibility flag back on the entity the doll borrowed this frame. */
    private static void restoreDollVisibility() {
        net.minecraft.world.entity.LivingEntity doll = dollUnhidden;
        dollUnhidden = null;
        if (doll == null) {
            return;
        }
        try {
            doll.setInvisible(true);
        } catch (Throwable ignored) {
            // entity gone with the replay
        }
    }

    /**
     * The recorded player entity, or the viewer when the recording does not name one. Read-only: the
     * visibility fix lives in {@link #recordedDoll}, which is the only place that hands the entity to
     * vanilla's renderer.
     */
    private static net.minecraft.world.entity.LivingEntity dollEntity() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return null;
        }
        Player camera = cameraPlayer(minecraft);
        UUID recorded = camera == null
                ? null
                : ReplayGuiStore.resolvedGuiUuid(camera.getUUID(), minecraft.level.dimension());
        if (recorded != null) {
            for (Player candidate : minecraft.level.players()) {
                if (candidate.getUUID().equals(recorded)) {
                    return candidate;
                }
            }
        }
        return minecraft.player;
    }

    /**
     * Fallback path: repaints the doll after {@code renderBg} when the {@code @Redirect} on
     * {@code renderEntityInInventoryFollowsMouse} did not fire (another mod replaced that call, or a
     * Minecraft update moved it). Only used when nothing was drawn through the redirect, so the double
     * model never comes back.
     */
    public static void paintRecordedDoll(GuiGraphics graphics,
                                         net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen,
                                         int mouseX, int mouseY) {
        GuiState state = paintingState;
        if (state == null || !(screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen inventory)) {
            return;
        }
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.level == null) {
                return;
            }
            net.minecraft.world.entity.LivingEntity doll = recordedDoll(minecraft.player);
            if (doll == null) {
                return;
            }
            int left = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) inventory)
                    .flashbackinventoryplus$leftPos();
            int top = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) inventory)
                    .flashbackinventoryplus$topPos();
            renderDollAt(graphics, left + 26, top + 8, left + 75, top + 78, 30, 0.0625f,
                    (float) mouseX, (float) mouseY, doll);
        } catch (Throwable t) {
            logOnce("doll: " + t, t);
        }
    }

    /**
     * True when the recorded screen class is vanilla's death screen. Compared through the class
     * object, never through a name literal: the recorded string is the runtime (intermediary) name
     * such as {@code net.minecraft.class_418}, and only {@code DeathScreen.class} is remapped to it.
     */
    public static boolean isDeathScreenClass(String className) {
        if (className == null || className.isEmpty()) {
            return false;
        }
        try {
            return Class.forName(className) == net.minecraft.client.gui.screens.DeathScreen.class;
        } catch (Throwable t) {
            return false;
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
        RealScreenHost.close();
        boundSession = -1;
        lastLoggedFailure = null;
        dollLoggedKey = "";
        layoutProbeKey = "";
        dragHoldSlots = new int[0];
        dragAnimationSlots = new int[0];
        lastDragLive = null;
        lastLocalSoundTick = Integer.MIN_VALUE;
        VANILLA_LOCAL_AT.clear();
        restoreDollVisibility();
        com.flashbackinventoryplus.keyframe.PerspectiveMode.clearOverride();
    }
}
