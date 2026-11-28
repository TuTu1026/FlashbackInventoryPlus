package com.flashbackinventoryplus.data;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

/** Contents of a container block entity near the recorded player (backup channel). */
public record ContainerSnapshot(String dimension, BlockPos pos, String title, ItemStack[] items) {

    public static ContainerSnapshot read(RegistryFriendlyByteBuf buf) {
        String dim = buf.readUtf();
        BlockPos pos = buf.readBlockPos();
        String title = buf.readUtf();
        int size = buf.readVarInt();
        ItemStack[] items = new ItemStack[size];
        for (int i = 0; i < size; i++) {
            items[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        return new ContainerSnapshot(dim, pos, title, items);
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(dimension);
        buf.writeBlockPos(pos);
        buf.writeUtf(title == null ? "" : title);
        buf.writeVarInt(items.length);
        for (ItemStack stack : items) {
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack == null ? ItemStack.EMPTY : stack);
        }
    }

    public boolean sameContent(ItemStack[] other) {
        if (other.length != items.length) {
            return false;
        }
        for (int i = 0; i < items.length; i++) {
            if (!ItemStack.matches(items[i], other[i])) {
                return false;
            }
        }
        return true;
    }

    /** Codec used only for debugging dumps. */
    public static final Codec<BlockPos> POS_CODEC = BlockPos.CODEC;
}
