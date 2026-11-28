package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

/** One villager / wandering-trader offer, captured field by field. */
public record OfferData(ItemStack costA, ItemStack costB, ItemStack result,
                        int uses, int maxUses, int xp, float priceMultiplier,
                        int demand, int specialPrice, boolean outOfStock) {

    public static OfferData read(RegistryFriendlyByteBuf buf) {
        return new OfferData(
                ItemStack.OPTIONAL_STREAM_CODEC.decode(buf),
                ItemStack.OPTIONAL_STREAM_CODEC.decode(buf),
                ItemStack.OPTIONAL_STREAM_CODEC.decode(buf),
                buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                buf.readFloat(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean());
    }

    public void write(RegistryFriendlyByteBuf buf) {
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, costA);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, costB);
        ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, result);
        buf.writeVarInt(uses);
        buf.writeVarInt(maxUses);
        buf.writeVarInt(xp);
        buf.writeFloat(priceMultiplier);
        buf.writeVarInt(demand);
        buf.writeVarInt(specialPrice);
        buf.writeBoolean(outOfStock);
    }
}
