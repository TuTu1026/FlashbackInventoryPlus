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
                           int xpLevel, float xpProgress, int totalXp, float health, Pose pose,
                           int perspective, boolean mayBuild) {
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
        int perspective = 0;
        try {
            perspective = net.minecraft.client.Minecraft.getInstance().options.getCameraType().ordinal();
        } catch (Throwable ignored) {
            // options not ready
        }
        return new Snapshot(items, inventory.selected,
                player.getFoodData().getFoodLevel(), player.getFoodData().getSaturationLevel(),
                player.getFoodData().getExhaustionLevel(),
                player.experienceLevel, player.experienceProgress, player.totalExperience,
                player.getHealth(), player.getPose(), perspective, player.getAbilities().mayBuild);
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
        applyPerspective(state.perspective());
        applySsrPerspective(state.ssrPerspective());
        // Lectern / some screens gate the "take book" button on mayBuild; mirror it so the button
        // layout matches what the recorded player saw (a spectator viewer would otherwise drop it).
        player.getAbilities().mayBuild = state.has(PlayerState.FLAG_MAYBUILD);
    }

    /** Applies only the recorded camera type, for plain world view where no GUI mirror runs. */
    public static void applyPerspectiveOnly(LocalPlayer player, PlayerState state) {
        if (state != null) {
            applyPerspective(state.perspective());
            applySsrPerspective(state.ssrPerspective());
        }
    }

    /** Restores the viewer's own camera type after the recorded frame has been drawn. */
    private static void applyPerspective(int ordinal) {
        try {
            net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
            net.minecraft.client.CameraType[] types = net.minecraft.client.CameraType.values();
            if (ordinal >= 0 && ordinal < types.length) {
                minecraft.options.setCameraType(types[ordinal]);
            }
        } catch (Throwable ignored) {
            // options unavailable
        }
    }

    /** Restores Shoulder Surfing Reloaded's own perspective enum via reflection (-1 = SSR absent). */
    private static void applySsrPerspective(int ssrOrdinal) {
        if (ssrOrdinal < 0) {
            return;
        }
        try {
            Class<?> perspectiveClass = Class.forName("com.github.exopandora.shouldersurfing.api.client.Perspective");
            Object[] values = (Object[]) perspectiveClass.getMethod("values").invoke(null);
            if (ssrOrdinal >= values.length) {
                return;
            }
            Object perspective = values[ssrOrdinal];
            Class<?> ssrClass = Class.forName("com.github.exopandora.shouldersurfing.api.client.IShoulderSurfing");
            Object instance = ssrClass.getMethod("getInstance").invoke(null);
            ssrClass.getMethod("changePerspective", perspectiveClass).invoke(instance, perspective);
        } catch (Throwable ignored) {
            // SSR not installed or its API changed: keep the vanilla camera type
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
        applyPerspective(snapshot.perspective());
        player.getAbilities().mayBuild = snapshot.mayBuild();
    }

    /** FoodData exposes public setters in 1.21.1, so no reflection is needed here. */
    private static void setFoodData(LocalPlayer player, int food, float saturation, float exhaustion) {
        player.getFoodData().setFoodLevel(food);
        player.getFoodData().setSaturation(saturation);
        player.getFoodData().setExhaustion(exhaustion);
    }
}