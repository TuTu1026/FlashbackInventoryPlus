package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.ContainerSnapshot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.Map;

/**
 * Backups the contents of container block entities around the player (default radius 12 blocks).
 * This is the fallback channel for data the open menu does not sync (e.g. the other half of a
 * double chest, or a container that is about to be opened in the next tick).
 */
public final class ContainerScanner {

    private final Map<BlockPos, Integer> lastHashes = new java.util.HashMap<>();

    public void scan(ClientLevel level, LocalPlayer player, Recorder.RecordSink sink) {
        int radius = Math.max(4, PlusConfig.get().containerScanRadius);
        long radiusSq = (long) radius * radius;
        int chunkRadius = (radius + 15) / 16;
        BlockPos center = player.blockPosition();
        for (int cz = center.getZ() >> 4, dz = -chunkRadius; dz <= chunkRadius; dz++) {
            for (int cx = center.getX() >> 4, dx = -chunkRadius; dx <= chunkRadius; dx++) {
                LevelChunk chunk = level.getChunk(cx + dx, cz + dz);
                if (chunk == null) {
                    continue;
                }
                for (Map.Entry<BlockPos, BlockEntity> entry : chunk.getBlockEntities().entrySet()) {
                    BlockPos pos = entry.getKey();
                    if (center.distSqr(pos) > radiusSq) {
                        continue;
                    }
                    BlockEntity blockEntity = entry.getValue();
                    if (!(blockEntity instanceof Container container)) {
                        continue;
                    }
                    ItemStack[] items = new ItemStack[container.getContainerSize()];
                    for (int i = 0; i < items.length; i++) {
                        items[i] = container.getItem(i).copy();
                    }
                    int hash = hash(items);
                    Integer previous = lastHashes.get(pos);
                    if (previous != null && previous == hash) {
                        continue;
                    }
                    lastHashes.put(pos, hash);
                    String title = blockEntity.getBlockState().getBlock().getName().getString();
                    sink.container(new ContainerSnapshot(level.dimension().location().toString(), pos, title, items));
                }
            }
        }
    }

    public void reset() {
        lastHashes.clear();
    }

    private static int hash(ItemStack[] items) {
        int hash = 1;
        for (ItemStack stack : items) {
            hash = hash * 31 + stack.getCount();
            hash = hash * 31 + stack.getItem().hashCode();
        }
        return hash;
    }
}
