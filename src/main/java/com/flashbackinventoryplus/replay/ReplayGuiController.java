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

    private ReplayGuiController() {
    }

    /** The single place where replay detection happens; drives everything the renderer reads. */
    public static void refreshReplayState() {
        boolean live = FlashbackBridge.isInReplay();
        replayLive = live;
        replayTickNow = live ? FlashbackBridge.replayTick() : 0;
        boolean exportingNow = live && FlashbackBridge.isExporting();
        exporting = exportingNow;
        if (!live) {
            observeExport(false);
            clearVanillaTitle();
            return;
        }
        observeExport(exportingNow);
    }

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
        if (!enabled) {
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
        return Minecraft.getInstance().screen == null;
    }

    /**
     * Whether the rebuilt screen should still receive forwarded keys/clicks. This stays true even
     * during a video export (where input is not locked) so exported frames follow the recorded
     * timeline; the toggle/play-pause and F1 keys are still allowed through by the lock mixins.
     */
    public static boolean isForwardingInput() {
        return enabled && PlusConfig.get().replayGuiEnabled && replayLive
                && Minecraft.getInstance().screen == null;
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
     * Draws the reconstructed screen. While {@code FIP: ON} this is the whole HUD pass: the caller
     * cancels {@code Gui.render} whatever happens here, so a failed rebuild shows a dimmed screen
     * instead of leaking the vanilla HUD (the misplaced hotbar and hearts) into the replay.
     */
    public static boolean render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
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
            clearVanillaTitle();
            return false;
        }
        if (!exporting) {
            InputLock.frameTouch(minecraft);
        }

        // Plain world view (no GUI open): the recorded camera type still has to follow the recording,
        // not just inside rebuilt screens.
        applyRecordedPerspective(minecraft);

        // Vanilla clears the depth buffer right after the HUD pass and only then renders screens.
        // We render the screen *inside* the HUD pass, so without this the depth buffer still holds
        // the level's depth: the item icons and the player model (both drawn in 3D, at z > 0 by the
        // vanilla code) get depth-rejected and vanish behind the backdrop - the "missing paper doll"
        // and the cursor hiding under the item stacks. Clearing here reproduces vanilla's baseline.
        try {
            com.mojang.blaze3d.systems.RenderSystem.clear(
                    org.lwjgl.opengl.GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
            com.mojang.blaze3d.systems.RenderSystem.enableDepthTest();
        } catch (Throwable ignored) {
            // headless / no GL context - nothing to fix here
        }

        int screenW = minecraft.getWindow().getGuiScaledWidth();
        int screenH = minecraft.getWindow().getGuiScaledHeight();

        float partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        // A crash here takes the whole game down mid-replay (the 21:08 NPE did exactly that), so the
        // death path is fenced off like every other render path.
        try {
            if (drawDeathScreen(graphics, partialTick, screenW, screenH)) {
                renderRecordedTitle(graphics, deltaTracker);
                return true;
            }
        } catch (Throwable t) {
            logOnce("death screen: " + t, t);
        }

        boolean drawn = drawRecordedGui(graphics, partialTick, screenW, screenH);
        renderRecordedTitle(graphics, deltaTracker);
        if (!drawn) {
            // Nothing to show (no GUI open at this tick, or the rebuild failed): say so instead of
            // letting the frame look like a broken replay. The world stays as it is - no dimming, the
            // player only sees the recorded scene plus the corner chip.
            renderStatusBadge(graphics);
        }
        return true;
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
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen) {
                graphics.fill(0, 0, screenW, screenH, 0xB3000000);
            }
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
                    screen.render(graphics, mouseX, mouseY, partialTick);
                } finally {
                    paintingState = null;
                }
                // Drawn inside the same scaled space as the screen, and after it: the pointer has to
                // sit above the carried stack and the tooltips, never underneath them.
                CursorRenderer.draw(graphics, mouseX, mouseY);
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
        String message;
        boolean hardcore = false;
        if (death != null) {
            // The screen closes exactly as the original did: once the recorded player respawned
            // (health back above zero) vanilla closed it - and that holds for hardcore too, where
            // the replay still shows the hardcore wording ("游戏结束！" / "旁观世界") while it lasts.
            if (state != null && state.health() > 0.0f) {
                return false;
            }
            message = death.message();
            hardcore = death.hardcore();
        } else {
            // Older recordings carry no death record; fall back to the recorded health so the screen
            // still appears, with a generic cause line.
            if (state == null || state.health() > 0.0f) {
                return false;
            }
            message = camera.getName().getString() + " 死了";
        }
        GuiState gui = ReplayGuiStore.guiAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        int[] mouse = recordedMouse(camera, replayTickNow, partialTick, gui);
        ReplayDeathScreen screen = ReplayDeathScreen.get(
                Component.literal(message == null || message.isEmpty() ? "?" : message), hardcore, screenW, screenH);
        graphics.pose().pushPose();
        try {
            screen.renderWithCursor(graphics, mouse == null ? -1 : mouse[0], mouse == null ? -1 : mouse[1], partialTick);
        } finally {
            graphics.pose().popPose();
        }
        renderStatusBadge(graphics);
        return true;
    }

    /** Applies the recorded camera type for plain world view (no rebuilt GUI in the way). */
    private static void applyRecordedPerspective(Minecraft minecraft) {
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            return;
        }
        PlayerState state = ReplayGuiStore.playerStateAt(
                camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        PlayerMirror.applyPerspectiveOnly(minecraft.player, state);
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
     * Replays the {@code /title} overlay.
     *
     * <p>Flashback has no title channel of its own (its jar contains no title action at all), so the
     * big text and the subtitle would simply be missing from every replay and every exported video.
     * We recorded the {@code Gui} fields and now write them back, then call vanilla's own
     * {@code renderTitle} - the same alpha ramp, the same 4x / 2x scaling, the same backdrop -
     * instead of imitating it.</p>
     */
    private static void renderRecordedTitle(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            clearVanillaTitle();
            return;
        }
        Player camera = cameraPlayer(minecraft);
        if (camera == null) {
            clearVanillaTitle();
            return;
        }
        com.flashbackinventoryplus.data.TitleData data =
                ReplayGuiStore.titleAt(camera.getUUID(), minecraft.level.dimension(), replayTickNow);
        if (data == null || !data.visible()) {
            clearVanillaTitle();
            return;
        }
        try {
            com.flashbackinventoryplus.mixin.GuiTitleAccessor access =
                    (com.flashbackinventoryplus.mixin.GuiTitleAccessor) (Object) minecraft.gui;
            access.flashbackinventoryplus$setTitle(Component.literal(data.title()));
            access.flashbackinventoryplus$setSubtitle(
                    data.subtitle().isEmpty() ? null : Component.literal(data.subtitle()));
            access.flashbackinventoryplus$setTitleFadeInTime(data.fadeIn());
            access.flashbackinventoryplus$setTitleStayTime(data.stay());
            access.flashbackinventoryplus$setTitleFadeOutTime(data.fadeOut());
            // Vanilla counts the display clock down from fadeIn + stay + fadeOut; the recording stored
            // the remaining ticks, so any seek position reproduces the original fade exactly.
            access.flashbackinventoryplus$setTitleTime(data.remaining());
            titlePushed = true;
            access.flashbackinventoryplus$renderTitle(graphics, deltaTracker);
        } catch (Throwable t) {
            logOnce("title: " + t, t);
        }
    }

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
            ReplayScreenFactory.initAuxiliaryComponents(screen, state);
            lastWidth = screen.width;
            lastHeight = screen.height;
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
                    "[FlashbackInventory+] doll: entity={} spectator={} invisible={} skin={} textureLoaded={}"
                            + " mouse=({}, {})",
                    viewer.getClass().getSimpleName(), viewer.isSpectator(), viewer.isInvisible(),
                    texture, present, state.mouseX, state.mouseY);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] doll diagnostics failed", t);
        }
    }

    /**
     * Repaints the inventory paper doll using the <em>recorded</em> player entity.
     *
     * <p>Vanilla ({@code InventoryScreen.renderBg}) calls
     * {@code renderEntityInInventoryFollowsMouse(..., this.minecraft.player)}. In a replay
     * {@code minecraft.player} is the flight-control stand-in the viewer rides along in, and its
     * skin comes from the replay's rebuilt player data - when that data is empty the model is drawn
     * with a black texture, which is exactly the "dead black corner" being reported.</p>
     *
     * <p>We re-run the very same vanilla routine (same bounding box, same scale, same
     * mouse-following rotation maths, so the doll keeps facing the recorded cursor) but with the
     * recorded player entity, which carries the skin stored in the replay file. Drawn immediately
     * after the vanilla pass at the identical spot, so it covers the black silhouette pixel for pixel
     * and is invisible when the original was fine.</p>
     */
    /**
     * Called from a mixin right after {@code AbstractContainerScreen.render} has drawn the
     * background, so the doll sits exactly where vanilla would have put it: under the slot items,
     * the labels and the hovered item's tooltip.
     *
     * <p>No-op unless we are the ones driving this screen (i.e. a replay with FIP: ON).</p>
     */
    public static void paintRecordedDoll(GuiGraphics graphics,
                                         net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> screen,
                                         int mouseX, int mouseY) {
        GuiState state = paintingState;
        if (state == null) {
            return;
        }
        try {
            drawDollFromRecordedPlayer(graphics, screen, state, mouseX, mouseY);
        } catch (Throwable t) {
            logOnce("doll: " + t, t);
        }
    }

    private static void drawDollFromRecordedPlayer(GuiGraphics graphics,
                                                   Screen screen,
                                                   GuiState state,
                                                   int mouseX, int mouseY) {
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.InventoryScreen inventory)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        Player camera = cameraPlayer(minecraft);
        UUID recorded = camera == null
                ? null
                : ReplayGuiStore.resolvedGuiUuid(camera.getUUID(), minecraft.level.dimension());
        Player doll = null;
        if (recorded != null) {
            for (Player candidate : minecraft.level.players()) {
                if (candidate.getUUID().equals(recorded)) {
                    doll = candidate;
                    break;
                }
            }
        }
        if (doll == null) {
            doll = minecraft.player;
        }
        if (doll == null) {
            return;
        }
        int left = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) inventory)
                .flashbackinventoryplus$leftPos();
        int top = ((com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor) inventory)
                .flashbackinventoryplus$topPos();
        net.minecraft.client.gui.screens.inventory.InventoryScreen.renderEntityInInventoryFollowsMouse(
                graphics, left + 26, top + 8, left + 75, top + 78, 30, 0.0625f,
                (float) mouseX, (float) mouseY, doll);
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
