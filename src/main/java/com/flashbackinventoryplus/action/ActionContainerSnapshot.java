package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.ContainerSnapshot;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

/** Contents of a nearby container block entity (backup channel for un-synced slot data). */
public final class ActionContainerSnapshot {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "container_snapshot");

    private static Object handle;

    private ActionContainerSnapshot() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionContainerSnapshot::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            ContainerSnapshot snapshot = ContainerSnapshot.read(buf);
            ReplayGuiStore.putContainer(FlashbackBridge.replayTick(replayServer), snapshot);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a container snapshot", t);
        }
    }
}
