package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.LocalSoundData;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * One client-local sound fired during recording (hurt, death, level-up, pickup...).
 *
 * <p>Separate from {@link ActionSound} on purpose: that channel carries flat UI clicks and is
 * replayed through the master bus, while these are ordinary positional world sounds that must keep
 * their coordinates, category and attenuation.</p>
 */
public final class ActionLocalSound {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "local_sound");

    private static Object handle;

    private ActionLocalSound() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionLocalSound::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            LocalSoundData data = LocalSoundData.read(buf);
            ReplayGuiStore.putLocalSound(uuid, dimension, FlashbackBridge.replayTick(replayServer), data);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a local sound record", t);
        }
    }
}