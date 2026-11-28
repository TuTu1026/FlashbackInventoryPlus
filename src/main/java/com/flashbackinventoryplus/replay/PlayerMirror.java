package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.data.PlayerState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/**
 * Temporarily overwrites the replay viewer's own player with the recorded player's data, so that
 * any screen or overlay that reads {@code Minecraft.getInstance().player} sees what the recorded
 * player saw (inventory, hotbar slot, food/saturation for AppleSkin, pose for the paper doll).
 * Everything is restored in {@link #restore}.
 */
public final class PlayerMirror {

    public record Snapshot(ItemStack[] items, int selected, int food, float saturation, float exhaustion,
                           int xpLevel, float xpProgress, int totalXp, float health, Pose pose) {
    }

    private PlayerMirror() {
    }

    public static Snapshot capture(LocalPlayer player) {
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
        return new Snapshot(items, inventory.selected,
                player.getFoodData().getFoodLevel(), player.getFoodData().getSaturationLevel(),
                player.getFoodData().getExhaustionLevel(),
                player.experienceLevel, player.experienceProgress, player.totalExperience,
                player.getHealth(), player.getPose());
    }

    public static void apply(LocalPlayer player, PlayerState state) {
        Inventory inventory = player.getInventory();
        for (int i = 0; i < 36; i++) {
            inventory.setItem(i, state.item(i).copy());
        }
        player.setItemSlot(EquipmentSlot.FEET, state.item(36).copy());
        player.setItemSlot(EquipmentSlot.LEGS, state.item(37).copy());
        player.setItemSlot(EquipmentSlot.CHEST, state.item(38).copy());
        player.setItemSlot(EquipmentSlot.HEAD, state.item(39).copy());
        player.setItemSlot(EquipmentSlot.OFFHAND, state.item(40).copy());
        inventory.selected = state.selected();

        setFoodData(player, state.foodLevel(), state.saturation(), state.exhaustion());
        player.experienceLevel = state.xpLevel();
        player.experienceProgress = state.xpProgress();
        player.totalExperience = state.totalXp();
        // Health is deliberately not written: setHealth() would fire the hurt animation / red tint
        // on the live player and is not needed by any screen we render.
        Pose[] poses = Pose.values();
        if (state.poseOrdinal() >= 0 && state.poseOrdinal() < poses.length) {
            try {
                player.setPose(poses[state.poseOrdinal()]);
            } catch (Throwable ignored) {
                // some poses cannot be forced on a client player
            }
        }
    }

    public static void restore(LocalPlayer player, Snapshot snapshot) {
        Inventory inventory = player.getInventory();
        for (int i = 0; i < 36; i++) {
            inventory.setItem(i, snapshot.items()[i].copy());
        }
        player.setItemSlot(EquipmentSlot.FEET, snapshot.items()[36].copy());
        player.setItemSlot(EquipmentSlot.LEGS, snapshot.items()[37].copy());
        player.setItemSlot(EquipmentSlot.CHEST, snapshot.items()[38].copy());
        player.setItemSlot(EquipmentSlot.HEAD, snapshot.items()[39].copy());
        player.setItemSlot(EquipmentSlot.OFFHAND, snapshot.items()[40].copy());
        inventory.selected = snapshot.selected();

        setFoodData(player, snapshot.food(), snapshot.saturation(), snapshot.exhaustion());
        player.experienceLevel = snapshot.xpLevel();
        player.experienceProgress = snapshot.xpProgress();
        player.totalExperience = snapshot.totalXp();
        try {
            player.setPose(snapshot.pose());
        } catch (Throwable ignored) {
            // ignore
        }
    }

    /** FoodData exposes public setters in 1.21.1, so no reflection is needed here. */
    private static void setFoodData(LocalPlayer player, int food, float saturation, float exhaustion) {
        player.getFoodData().setFoodLevel(food);
        player.getFoodData().setSaturation(saturation);
        player.getFoodData().setExhaustion(exhaustion);
    }
}