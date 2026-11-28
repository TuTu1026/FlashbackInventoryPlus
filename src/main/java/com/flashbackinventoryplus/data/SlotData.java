package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

/** One GUI slot: index in the menu, its GUI-local position, and its item. */
public record SlotData(int index, int x, int y, ItemStack stack) {

    public static SlotData read(RegistryFriendlyByteBuf buf) {
        int index = buf.readVarInt();
        int x = buf.readVarInt();
        int y = buf.readVarInt();
        ItemStack stack = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        return new SlotData(index, x, y, stack);
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(index);
        buf.writeVarInt(x);
        buf.writeVarInt(y);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
    }

    /** Identity used for delta detection (item + count + component data). */
    public boolean sameAs(SlotData other) {
        if (other == null) {
            return false;
        }
        if (x != other.x || y != other.y) {
            return false;
        }
        return ItemStack.matches(stack, other.stack);
    }
}
