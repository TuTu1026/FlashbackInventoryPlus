package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.data.GuiFrame;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/** Carries one {@link GuiFrame} (keyframe or delta) into the .flashback file. */
public final class ActionGuiFrame {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "gui_frame");

    private static Object handle;

    private ActionGuiFrame() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionGuiFrame::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceLocation dimensionLocation = buf.readResourceLocation();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, dimensionLocation);
            GuiFrame frame = GuiFrame.read(buf);
            // The tick is stamped here, by the replay clock, so the recorder never has to guess it.
            frame.tick = FlashbackBridge.replayTick(replayServer);
            boolean stonecutter = frame.menuClass != null
                    && (frame.menuClass.contains("StonecutterMenu") || frame.menuClass.contains("class_3971"));
            if (stonecutter) {
                int synthetic = 0;
                for (com.flashbackinventoryplus.data.SlotData s : frame.slots) {
                    if (s.index() >= 1000) {
                        synthetic++;
                    }
                }
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] decoded gui frame tick={} slots={} synthetic={} keyframe={}",
                        frame.tick, frame.slots.size(), synthetic, frame.keyframe);
            }
            ReplayGuiStore.putGui(uuid, dimension, frame);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a gui frame", t);
        }
    }
}
