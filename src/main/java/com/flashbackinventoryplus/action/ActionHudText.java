package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.HudTextData;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * HUD text above the hotbar - the action-bar line plus the recent-chat block - one record per change.
 *
 * <p>Separate from {@link ActionTitle} so recordings made before this channel existed still load:
 * the action name and payload are new, and an old file simply never carries them.</p>
 */
public final class ActionHudText {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "hud_text");

    private static Object handle;

    private ActionHudText() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionHudText::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            HudTextData data = HudTextData.read(buf);
            ReplayGuiStore.putHudText(uuid, dimension, FlashbackBridge.replayTick(replayServer), data);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a HUD text record", t);
        }
    }
}