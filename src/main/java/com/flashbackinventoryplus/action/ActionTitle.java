package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.TitleData;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * The {@code /title} overlay, one record per tick while it changes.
 *
 * <p>Flashback itself does not record title packets (its jar has no title action at all), so a plain
 * replay never shows the big text. This action is our own channel for it.</p>
 */
public final class ActionTitle {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "title");

    private static Object handle;

    private ActionTitle() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionTitle::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            TitleData data = TitleData.read(buf);
            ReplayGuiStore.putTitle(uuid, dimension, FlashbackBridge.replayTick(replayServer), data);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a title record", t);
        }
    }
}
