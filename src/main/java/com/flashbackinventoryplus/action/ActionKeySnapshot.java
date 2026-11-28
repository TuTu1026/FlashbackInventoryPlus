package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.KeySnapshot;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/** Held-key / mouse-button state for the replay key display. */
public final class ActionKeySnapshot {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "key_snapshot");

    private static Object handle;

    private ActionKeySnapshot() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionKeySnapshot::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            KeySnapshot snapshot = KeySnapshot.read(buf);
            ReplayGuiStore.putKeys(uuid, dimension, FlashbackBridge.replayTick(replayServer), snapshot);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a key snapshot", t);
        }
    }
}
