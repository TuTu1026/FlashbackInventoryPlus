package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.DeathInfo;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * The death moment of the recorded player: the exact message the game would have printed, and
 * whether the world was hardcore. Written once per death; the replay shows a real
 * {@code DeathScreen} from that tick onwards.
 */
public final class ActionDeath {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "death");

    private static Object handle;

    private ActionDeath() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionDeath::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            DeathInfo info = DeathInfo.read(buf);
            ReplayGuiStore.putDeath(uuid, dimension, FlashbackBridge.replayTick(replayServer), info);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a death record", t);
        }
    }
}
