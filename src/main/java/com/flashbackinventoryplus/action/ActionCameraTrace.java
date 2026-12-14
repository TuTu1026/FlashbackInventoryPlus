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
 * One tick's shoulder camera trace: up to 80 samples of {@code x, y, z, yaw, pitch}, taken at 60 Hz.
 *
 * <p>Written only while the shoulder perspective was active during the recording, so a file without
 * this action simply has no shoulder camera data and replays through Flashback's camera path.</p>
 */
public final class ActionCameraTrace {

    public static final ResourceLocation NAME = ResourceLocation.fromNamespaceAndPath(
            FlashbackInventoryPlus.MOD_ID, "camera_trace");

    private static Object handle;

    private ActionCameraTrace() {
    }

    public static void register() {
        handle = FlashbackBridge.registerAction(NAME, ActionCameraTrace::onHandle);
    }

    public static void write(FlashbackBridge.WriterTask task) {
        FlashbackBridge.submit(handle, task);
    }

    private static void onHandle(Object replayServer, RegistryFriendlyByteBuf buf) {
        try {
            UUID uuid = buf.readUUID();
            ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, buf.readResourceLocation());
            int count = buf.readUnsignedByte();
            double[] trace = new double[count * com.flashbackinventoryplus.record.CameraSampler.FIELDS];
            for (int i = 0; i < trace.length; i++) {
                trace[i] = buf.readDouble();
            }
            ReplayGuiStore.putCamera(uuid, dimension, FlashbackBridge.replayTick(replayServer), trace);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] could not read a camera trace", t);
        }
    }
}