package com.flashbackinventoryplus;

import com.flashbackinventoryplus.action.ActionContainerSnapshot;
import com.flashbackinventoryplus.action.ActionDeath;
import com.flashbackinventoryplus.action.ActionGuiFrame;
import com.flashbackinventoryplus.action.ActionKeySnapshot;
import com.flashbackinventoryplus.action.ActionCameraTrace;
import com.flashbackinventoryplus.action.ActionLocalSound;
import com.flashbackinventoryplus.action.ActionMouseTrace;
import com.flashbackinventoryplus.action.ActionPlayerState;
import com.flashbackinventoryplus.action.ActionSound;
import com.flashbackinventoryplus.action.ActionHudText;
import com.flashbackinventoryplus.action.ActionTitle;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.ContainerSnapshot;
import com.flashbackinventoryplus.data.GuiFrame;
import com.flashbackinventoryplus.data.KeySnapshot;
import com.flashbackinventoryplus.data.PlayerState;
import com.flashbackinventoryplus.record.Recorder;
import com.flashbackinventoryplus.replay.InputLock;
import com.flashbackinventoryplus.replay.ReplayGuiController;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.lwjgl.glfw.GLFW;

public class FlashbackInventoryPlus implements ClientModInitializer {
    private static boolean loggedToggleKey;

    public static final String MOD_ID = "flashback_inventory_plus";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static KeyMapping toggleKey;

    /** Set while we inject an F1 ourselves, so the input lock lets that synthetic event through. */
    private static boolean syntheticKey;
    /** True when we hid Flashback's editor UI with F1 and still have to un-hide it. */
    private static boolean editorHiddenByUs;
    /** Edge detection for the GLFW-level hotkey polling (see {@link #pollHotkeys}). */
    private static boolean wasToggleDown;
    private static boolean wasPauseDown;

    public static boolean syntheticKey() {
        return syntheticKey;
    }

    /**
     * Play/pause stays usable while locked: pausing a replay is read-only, and a viewer needs to be
     * able to stop on a frame. The key is Flashback's own binding, which sits on {@code P}.
     */
    public static boolean isPlayPauseKey(int key, int scancode) {
        return key == org.lwjgl.glfw.GLFW.GLFW_KEY_P;
    }

    /**
     * Presses F1 for the game, which is what Flashback binds its "hide the editor UI" action to.
     * This turns the takeover into a real full-screen view: recording only, no panels or timeline.
     */
    public static void pressF1() {
        Minecraft minecraft = Minecraft.getInstance();
        try {
            long window = minecraft.getWindow().getWindow();
            int scancode = org.lwjgl.glfw.GLFW.glfwGetKeyScancode(org.lwjgl.glfw.GLFW.GLFW_KEY_F1);
            syntheticKey = true;
            try {
                minecraft.keyboardHandler.keyPress(window, org.lwjgl.glfw.GLFW.GLFW_KEY_F1, scancode,
                        org.lwjgl.glfw.GLFW.GLFW_PRESS, 0);
                minecraft.keyboardHandler.keyPress(window, org.lwjgl.glfw.GLFW.GLFW_KEY_F1, scancode,
                        org.lwjgl.glfw.GLFW.GLFW_RELEASE, 0);
            } finally {
                syntheticKey = false;
            }
        } catch (Throwable t) {
            LOGGER.warn("[FlashbackInventory+] could not send F1 to Flashback", t);
        }
    }

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    /**
     * ResourceLocation of the bundled custom button click clip
     * ({@code assets/.../sounds/button_click.ogg}, mapped in {@code sounds.json}). The replay side
     * plays this for every recorded UI event instead of resolving a vanilla sound event, so the
     * feedback always matches the provided clip rather than a lever/dispenser/ambient source.
     */
    public static final ResourceLocation BUTTON_CLICK = id("button_click");

    @Override
    public void onInitializeClient() {
        PlusConfig.get();
        Recorder.install(new RecordingSink());
        registerActions();
        registerKeyframeTypes();

        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.flashbackinventoryplus.toggle",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_GRAVE,
                "key.categories.misc"));
        // No /fip: the ` key is the only entry point, and the input lock always lets it through.
        registerAuthorCommand();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            // Key names can only be resolved once GLFW is up, so the bind log waits for the first tick.
            if (!loggedToggleKey) {
                loggedToggleKey = true;
                LOGGER.info("[FlashbackInventory+] toggle key = {} (change it under Options > Controls > Miscellaneous)",
                        toggleKey.getTranslatedKeyMessage().getString());
            }
            Recorder.onClientTick();
            ReplayGuiController.refreshReplayState();
            InputLock.update(client);
            pollHotkeys(client);
        });

        LOGGER.info("[FlashbackInventory+] ready (Flashback 0.39.x / MC 1.21-1.21.1)");
    }

    /**
     * Reads the two hotkeys straight from GLFW instead of through {@code KeyMapping}.
     *
     * <p>Why: Minecraft only dispatches key bindings while no Screen is open, and Flashback's editor
     * swallows key events before they reach {@code KeyboardHandler}. Either way the toggle could
     * become unreachable exactly when the player is stuck behind a locked, full-screen replay - which
     * is precisely the one situation where it must always work. Polling the physical key state per
     * tick has no such dependency: it works with a screen open, with the editor focused, and even
     * after a failed rebuild.</p>
     */
    private static void pollHotkeys(Minecraft client) {
        try {
            long window = client.getWindow().getWindow();
            boolean toggleDown = isToggleDown(window);
            if (toggleDown && !wasToggleDown) {
                toggleFeature(client);
            }
            wasToggleDown = toggleDown;

            // P: Flashback's play/pause. Read-only, so the viewer keeps it while locked - and since
            // the editor no longer receives key events, we forward it to the replay server ourselves.
            boolean pauseDown = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_P) == GLFW.GLFW_PRESS;
            if (pauseDown && !wasPauseDown && InputLock.isLocked()) {
                FlashbackBridge.togglePause();
            }
            wasPauseDown = pauseDown;
        } catch (Throwable ignored) {
            // window not ready yet
        }
    }

    private static boolean isToggleDown(long window) {
        KeyMapping mapping = toggleKey;
        if (mapping == null) {
            return false;
        }
        InputConstants.Key key;
        try {
            key = InputConstants.getKey(mapping.saveString());
        } catch (Throwable t) {
            key = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_GRAVE_ACCENT);
        }
        if (key.getType() != InputConstants.Type.KEYSYM) {
            return false;
        }
        return GLFW.glfwGetKey(window, key.getValue()) == GLFW.GLFW_PRESS;
    }

    /** Flips the feature, tells the player, and aligns the editor UI / cursor state immediately. */
    private static void toggleFeature(Minecraft client) {
        // Before any recorded player is being spectated the takeover cannot rebuild a GUI, so the
        // backtick toggle is ignored (the badge shows the "select a player first" hint instead).
        if (!ReplayGuiController.enabled && !ReplayGuiController.hasSpectatorPlayer(client)) {
            LOGGER.info("[FlashbackInventory+] toggle ignored: no spectator player selected");
            return;
        }
        ReplayGuiController.enabled = !ReplayGuiController.enabled;
        LOGGER.info("[FlashbackInventory+] GUI replay switched {}",
                ReplayGuiController.enabled ? "ON" : "OFF");
        if (FlashbackBridge.isInReplay() && client.player != null && client.level != null) {
            LOGGER.info("[FlashbackInventory+] {}", ReplayGuiStore.describe(
                    client.player.getUUID(), client.level.dimension(), FlashbackBridge.replayTick()));
        }
        if (client.player != null) {
            // Chat line rather than an action-bar flash: it stays readable and also lands in the log,
            // which matters when replaying a recording made elsewhere.
            // Muted by request: the chip in the corner already shows the state, and a chat line on
            // every ` press pollutes the recorded chat itself.
        }
        InputLock.update(client);
        // Full screen: Flashback hides its editor UI on F1, so the takeover also presses it.
        // Re-evaluated every toggle, so enabling the key before the replay finished loading still
        // ends up full screen once it goes live.
        if (ReplayGuiController.isTakeoverActive()) {
            if (!editorHiddenByUs) {
                editorHiddenByUs = true;
                pressF1();
            }
        } else if (editorHiddenByUs) {
            editorHiddenByUs = false;
            pressF1();
        }
    }
    /** True when the pressed key/scan code is the toggle binding; the input lock always lets it through. */
    public static boolean toggleKeyMatches(int key, int scancode) {
        KeyMapping mapping = toggleKey;
        return mapping != null && mapping.matches(key, scancode);
    }

    /** Self-only chat line for the {@code /fipa} author command. */
    private static void registerAuthorCommand() {
        try {
            ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                    ClientCommandManager.literal("fipa").executes(context -> {
                        context.getSource().sendFeedback(
                                Component.literal("FlashbackInventoryPlus Author: \u5955\u6977Yikai"));
                        return 1;
                    })));
        } catch (Throwable t) {
            LOGGER.warn("[FlashbackInventory+] could not register /fipa", t);
        }
    }

    /** Registers our four custom actions. Runs during mod init, before any replay can be opened. */
    private static void registerActions() {
        try {
            ActionGuiFrame.register();
            ActionPlayerState.register();
            ActionKeySnapshot.register();
            ActionContainerSnapshot.register();
            ActionMouseTrace.register();
        ActionCameraTrace.register();
            ActionDeath.register();
            ActionHudText.register();
        ActionTitle.register();
            ActionSound.register();
        ActionLocalSound.register();
            LOGGER.info("[FlashbackInventory+] custom actions registered (gui_frame, player_state, key_snapshot, container_snapshot, mouse_trace, death, title, sound, local_sound)");
        } catch (Throwable t) {
            LOGGER.warn("[FlashbackInventory+] could not register custom actions", t);
        }
    }

    /**
     * Adds the FIP keyframe types to Flashback's timeline registry.
     *
     * <p>Registration has to happen once, early (before any project JSON is read), because a
     * {@code Perspective} track is deserialised by looking its id up in this registry.</p>
     */
    private static void registerKeyframeTypes() {
        try {
            com.moulberry.flashback.keyframe.KeyframeRegistry.register(
                    com.flashbackinventoryplus.keyframe.PerspectiveKeyframeType.INSTANCE);
            LOGGER.info("[FlashbackInventory+] keyframe type registered: Perspective (id=perspective, values 1-3)");
        } catch (Throwable t) {
            LOGGER.warn("[FlashbackInventory+] could not register the Perspective keyframe type", t);
        }
    }

    /** Human-readable one-liner used by the /fip command and the toggle logging. */
    private static String statusLine() {
        Minecraft minecraft = Minecraft.getInstance();
        String on = ReplayGuiController.enabled ? "ON" : "OFF";
        if (!FlashbackBridge.isInReplay()) {
            return "[FlashbackInventory+] GUI replay " + on + " · not in a replay (recording side is armed)";
        }
        int tick = FlashbackBridge.replayTick();
        if (minecraft.player == null || minecraft.level == null) {
            return "[FlashbackInventory+] GUI replay " + on + " · replay tick " + tick;
        }
        return "[FlashbackInventory+] GUI replay " + on + " · tick " + tick + " · "
                + ReplayGuiStore.describe(minecraft.player.getUUID(), minecraft.level.dimension(), tick);
    }

    private record PlayerContext(LocalPlayer player, ResourceLocation dimension) {
    }

    private static PlayerContext context() {
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return null;
        }
        return new PlayerContext(player, minecraft.level.dimension().location());
    }

    private static final class RecordingSink implements Recorder.RecordSink {

        @Override
        public void gui(GuiFrame frame) {
            PlayerContext context = context();
            if (context == null) {
                return;
            }
            ActionGuiFrame.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                frame.write(buf);
            });
        }

        @Override
        public void player(PlayerState state) {
            PlayerContext context = context();
            if (context == null) {
                return;
            }
            ActionPlayerState.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                state.write(buf);
            });
        }

        @Override
        public void keys(KeySnapshot snapshot) {
            PlayerContext context = context();
            if (context == null) {
                return;
            }
            ActionKeySnapshot.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                snapshot.write(buf);
            });
        }

        @Override
        public void container(ContainerSnapshot snapshot) {
            ActionContainerSnapshot.write((writer, buf) -> snapshot.write(buf));
        }

        @Override
        public void death(com.flashbackinventoryplus.data.DeathInfo info) {
            PlayerContext context = context();
            if (context == null || info == null) {
                return;
            }
            ActionDeath.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                info.write(buf);
            });
        }

        @Override
        public void title(com.flashbackinventoryplus.data.TitleData data) {
            PlayerContext context = context();
            if (context == null || data == null) {
                return;
            }
            ActionTitle.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                data.write(buf);
            });
        }

        @Override
        public void hudText(com.flashbackinventoryplus.data.HudTextData data) {
            PlayerContext context = context();
            if (context == null || data == null) {
                return;
            }
            ActionHudText.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                data.write(buf);
            });
        }

        @Override
        public void mouse(float[] trace) {            PlayerContext context = context();            if (context == null || trace == null) {
                return;
            }
            int count = Math.min(255, trace.length / 2);
            ActionMouseTrace.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                buf.writeByte(count);
                for (int i = 0; i < count * 2; i++) {
                    buf.writeFloat(trace[i]);
                }
            });
        }

        @Override
        public void camera(double[] trace) {
            PlayerContext context = context();
            if (context == null || trace == null) {
                return;
            }
            int fields = com.flashbackinventoryplus.record.CameraSampler.FIELDS;
            int count = Math.min(255, trace.length / fields);
            ActionCameraTrace.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                buf.writeByte(count);
                for (int i = 0; i < count * fields; i++) {
                    buf.writeDouble(trace[i]);
                }
            });
        }

        @Override
        public void sound(com.flashbackinventoryplus.data.SoundData data) {
            PlayerContext context = context();
            if (context == null || data == null) {
                return;
            }
            ActionSound.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                data.write(buf);
            });
        }

        @Override
        public void localSound(com.flashbackinventoryplus.data.LocalSoundData data) {
            PlayerContext context = context();
            if (context == null || data == null) {
                return;
            }
            ActionLocalSound.write((writer, buf) -> {
                buf.writeUUID(context.player().getUUID());
                buf.writeResourceLocation(context.dimension());
                data.write(buf);
            });
        }
    }
}
