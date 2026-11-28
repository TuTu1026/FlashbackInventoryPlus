package com.flashbackinventoryplus.mixin;

import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/**
 * Reaches the menu's synced integer slots (furnace progress, anvil cost, enchant levels...).
 * <p>
 * A Mixin accessor is used instead of {@code getDeclaredField("dataSlots")} on purpose: at runtime
 * Minecraft classes carry intermediary names, so reflecting by a hard-coded Mojang name silently
 * returns nothing. Accessor targets are remapped by the Mixin annotation processor, so they work
 * in both the dev and the production environment.
 */
@Mixin(AbstractContainerMenu.class)
public interface AbstractContainerMenuAccessor {

    @Accessor("dataSlots")
    List<DataSlot> flashbackinventoryplus$dataSlots();
}
