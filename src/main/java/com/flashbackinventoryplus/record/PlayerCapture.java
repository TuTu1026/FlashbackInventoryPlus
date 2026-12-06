package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.data.PlayerState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Snapshots the local player's own state, which the GUI/HUD mirror and AppleSkin rely on. */
public final class PlayerCapture {

    private PlayerCapture() {
    }

    public static PlayerState capture(LocalPlayer player) {
        Inventory inventory = player.getInventory();
        ItemStack[] items = new ItemStack[PlayerState.SLOT_COUNT];
        for (int i = 0; i < 36; i++) {
            items[i] = inventory.getItem(i).copy();
        }
        items[36] = player.getItemBySlot(EquipmentSlot.FEET).copy();
        items[37] = player.getItemBySlot(EquipmentSlot.LEGS).copy();
        items[38] = player.getItemBySlot(EquipmentSlot.CHEST).copy();
        items[39] = player.getItemBySlot(EquipmentSlot.HEAD).copy();
        items[40] = player.getItemBySlot(EquipmentSlot.OFFHAND).copy();

        int flags = 0;
        if (player.isSprinting()) {
            flags |= PlayerState.FLAG_SPRINTING;
        }
        if (player.isShiftKeyDown()) {
            flags |= PlayerState.FLAG_SHIFT_DOWN;
        }
        if (player.getAbilities().flying) {
            flags |= PlayerState.FLAG_FLYING;
        }
        if (player.isSwimming()) {
            flags |= PlayerState.FLAG_SWIMMING;
        }
        if (player.isUsingItem()) {
            flags |= PlayerState.FLAG_USING_ITEM;
        }
        if (player.isBlocking()) {
            flags |= PlayerState.FLAG_BLOCKING;
        }
        if (player.onGround()) {
            flags |= PlayerState.FLAG_ON_GROUND;
        }
        if (player.isCreative()) {
            flags |= PlayerState.FLAG_CREATIVE;
        }
        if (player.getAbilities().mayBuild) {
            flags |= PlayerState.FLAG_MAYBUILD;
        }

        int perspective = 0;
        try {
            perspective = net.minecraft.client.Minecraft.getInstance().options.getCameraType().ordinal();
        } catch (Throwable ignored) {
            // options not ready: stay first person
        }

        // Shoulder Surfing Reloaded: record its own perspective enum ordinal (-1 if SSR absent).
        int ssrPerspective = -1;
        try {
            Class<?> perspectiveClass = Class.forName("com.github.exopandora.shouldersurfing.api.client.Perspective");
            Object current = perspectiveClass.getMethod("current").invoke(null);
            if (current instanceof Enum<?> e) {
                ssrPerspective = e.ordinal();
            }
        } catch (Throwable ignored) {
            // SSR not installed: leave -1
        }

        return new PlayerState(
                items,
                inventory.selected,
                player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(),
                player.getFoodData().getExhaustionLevel(),
                player.experienceLevel,
                player.experienceProgress,
                player.totalExperience,
                player.getHealth(),
                player.getPose().ordinal(),
                (byte) flags,
                perspective,
                ssrPerspective);
    }

    /** Cheap change detection: item identity + counts + flags, without hashing NBT. */
    public static int hash(PlayerState state) {
        int hash = 1;
        for (ItemStack stack : state.items()) {
            hash = hash * 31 + stack.getCount();
            hash = hash * 31 + stack.getItem().hashCode();
        }
        hash = hash * 31 + state.selected();
        hash = hash * 31 + state.foodLevel();
        hash = hash * 31 + Float.floatToIntBits(state.saturation());
        hash = hash * 31 + state.xpLevel();
        hash = hash * 31 + state.flags();
        hash = hash * 31 + state.perspective();
        return hash;
    }
}
