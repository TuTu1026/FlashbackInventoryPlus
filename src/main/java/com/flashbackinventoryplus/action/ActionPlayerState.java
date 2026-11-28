package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.PlayerState;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/** Player state changes (inventory, food/saturation, pose...) used by the GUI mirror + AppleSkin. */
public final class ActionPlayerState {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "player_state");

    private static Object handle;

    private ActionPlayerState() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionPlayerState::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            PlayerState state = PlayerState.read(buf);
            ReplayGuiStore.putPlayerState(uuid, dimension, FlashbackBridge.replayTick(replayServer), state);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a player state", t);
        }
    }
}
