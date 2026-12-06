package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.item.ItemStack;

/**
 * A snapshot of everything the local player's own state contributes to a GUI or HUD:
 * inventory (36 main + 4 armour + 1 offhand), selected hotbar slot, food/saturation (AppleSkin),
 * experience, health, pose and pose flags (paper doll).
 */
public record PlayerState(
        ItemStack[] items,
        int selected,
        int foodLevel,
        float saturation,
        float exhaustion,
        int xpLevel,
        float xpProgress,
        int totalXp,
        float health,
        int poseOrdinal,
        int flags,
        int perspective,
        int ssrPerspective
) {

    public static final int SLOT_COUNT = 41;

    public static final int FLAG_SPRINTING = 1;
    public static final int FLAG_SHIFT_DOWN = 1 << 1;
    public static final int FLAG_FLYING = 1 << 2;
    public static final int FLAG_SWIMMING = 1 << 3;
    public static final int FLAG_USING_ITEM = 1 << 4;
    public static final int FLAG_BLOCKING = 1 << 5;
    public static final int FLAG_ON_GROUND = 1 << 6;
    public static final int FLAG_CREATIVE = 1 << 7;
    public static final int FLAG_MAYBUILD = 1 << 8;

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    public ItemStack item(int index) {
        if (index < 0 || index >= items.length) {
            return ItemStack.EMPTY;
        }
        return items[index];
    }

    public static PlayerState read(RegistryFriendlyByteBuf buf) {
        ItemStack[] items = new ItemStack[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            items[i] = ItemStack.OPTIONAL_STREAM_CODEC.decode(buf);
        }
        return new PlayerState(
                items,
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readFloat(),
                buf.readFloat(),
                buf.readVarInt(),
                buf.readFloat(),
                buf.readVarInt(),
                buf.readFloat(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt(),
                buf.readVarInt());
    }

    public void write(RegistryFriendlyByteBuf buf) {
        for (int i = 0; i < SLOT_COUNT; i++) {
            ItemStack stack = items[i] == null ? ItemStack.EMPTY : items[i];
            ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, stack);
        }
        buf.writeVarInt(selected);
        buf.writeVarInt(foodLevel);
        buf.writeFloat(saturation);
        buf.writeFloat(exhaustion);
        buf.writeVarInt(xpLevel);
        buf.writeFloat(xpProgress);
        buf.writeVarInt(totalXp);
        buf.writeFloat(health);
        buf.writeVarInt(poseOrdinal);
        buf.writeVarInt(flags);
        buf.writeVarInt(perspective);
        buf.writeVarInt(ssrPerspective);
    }
}
