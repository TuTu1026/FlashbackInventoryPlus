package com.flashbackinventoryplus;

import com.flashbackinventoryplus.action.ActionContainerSnapshot;
import com.flashbackinventoryplus.action.ActionGuiFrame;
import com.flashbackinventoryplus.action.ActionKeySnapshot;
import com.flashbackinventoryplus.action.ActionPlayerState;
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
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;


public class FlashbackInventoryPlus implements ClientModInitializer {
    private static boolean loggedToggleKey;

    public static final String MOD_ID = "flashback_inventory_plus";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static KeyMapping toggleKey;

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitializeClient() {
        PlusConfig.get();
        Recorder.install(new RecordingSink());
        registerActions();

        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.flashbackinventoryplus.toggle",
                InputConstants.Type.KEYSYM,
                InputConstants.KEY_GRAVE,
                "key.categories.misc"));
        // No /fip: the ` key is the only entry point, and the input lock always lets it through.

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
            while (toggleKey.consumeClick()) {
                ReplayGuiController.enabled = !ReplayGuiController.enabled;
                LOGGER.info("[FlashbackInventory+] GUI replay switched {}",
                        ReplayGuiController.enabled ? "ON" : "OFF");
                if (FlashbackBridge.isInReplay() && client.player != null && client.level != null) {
                    LOGGER.info("[FlashbackInventory+] {}", ReplayGuiStore.describe(
                            client.player.getUUID(), client.level.dimension(), FlashbackBridge.replayTick()));
                }
                if (client.player != null) {
                    // Chat line rather than an action-bar flash: it stays readable and also lands
                    // in the log, which matters when replaying a recording made elsewhere.
                    client.player.displayClientMessage(
                            net.minecraft.network.chat.Component.translatable(
                                    ReplayGuiController.enabled
                                            ? "flashbackinventoryplus.toggle.on"
                                            : "flashbackinventoryplus.toggle.off"), false);
                }
                // Restore / hide the cursor right away instead of waiting for the next tick.
                InputLock.update(client);
            }
        });

        LOGGER.info("[FlashbackInventory+] ready (Flashback 0.39.x / MC 1.21.1)");
    }

    /** True when the pressed key/scan code is the toggle binding; the input lock always lets it through. */
    public static boolean toggleKeyMatches(int key, int scancode) {
        KeyMapping mapping = toggleKey;
        return mapping != null && mapping.matches(key, scancode);
    }

    /** Registers our four custom actions. Runs during mod init, before any replay can be opened. */
    private static void registerActions() {
        try {
            ActionGuiFrame.register();
            ActionPlayerState.register();
            ActionKeySnapshot.register();
            ActionContainerSnapshot.register();
            LOGGER.info("[FlashbackInventory+] custom actions registered (gui_frame, player_state, key_snapshot, container_snapshot)");
        } catch (Throwable t) {
            LOGGER.warn("[FlashbackInventory+] could not register custom actions", t);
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
    }
}