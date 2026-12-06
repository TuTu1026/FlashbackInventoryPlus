package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.SoundData;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * One short UI sound fired during recording (the button "哒").
 *
 * <p>Rebuilt screens are never actually clicked in a replay, so vanilla's button sound does not
 * fire by itself; this channel replays it at the recorded tick.</p>
 */
public final class ActionSound {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "sound");

    private static Object handle;

    private ActionSound() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionSound::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            SoundData data = SoundData.read(buf);
            ReplayGuiStore.putSound(uuid, dimension, FlashbackBridge.replayTick(replayServer), data);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a sound record", t);
        }
    }
}
