package com.flashbackinventoryplus.action;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.compat.FlashbackBridge;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * One tick's cursor trace: up to 80 positions sampled at 50 Hz, interleaved {@code x, y}.
 *
 * <p>Where {@link ActionGuiFrame} carries a single cursor position per tick (20 Hz, visibly steppy),
 * this action makes the recorded pointer move at the rate it really moved. The replay spreads the
 * samples evenly across the tick's partial progress.</p>
 */
public final class ActionMouseTrace {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "mouse_trace");

    private static Object handle;

    private ActionMouseTrace() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionMouseTrace::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            int count = buf.readUnsignedByte();
            float[] trace = new float[count * 2];
            for (int i = 0; i < trace.length; i++) {
                trace[i] = buf.readFloat();
            }
            ReplayGuiStore.putMouse(uuid, dimension, FlashbackBridge.replayTick(replayServer), trace);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a cursor trace", t);
        }
    }
}
