package com.flashbackinventoryplus.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Set;

/** Reads the container screen's layout without hard-coding Mojang field names at runtime. */
@Mixin(AbstractContainerScreen.class)
public interface AbstractContainerScreenAccessor {

    @Accessor("leftPos")
    int flashbackinventoryplus$leftPos();

    @Accessor("topPos")
    int flashbackinventoryplus$topPos();

    @Accessor("imageWidth")
    int flashbackinventoryplus$imageWidth();

    @Accessor("imageHeight")
    int flashbackinventoryplus$imageHeight();

    /** Slots the cursor has swept over during a drag-split. */
    @Accessor("quickCraftSlots")
    Set<Slot> flashbackinventoryplus$quickCraftSlots();

    /** True from the moment a slot drag starts until the button is released. */
    @Accessor("isQuickCrafting")
    boolean flashbackinventoryplus$isQuickCrafting();

    /** 0 = even split, 1 = one item each, 2 = fill to the stack limit. */
    @Accessor("quickCraftingType")
    int flashbackinventoryplus$quickCraftingType();
}
