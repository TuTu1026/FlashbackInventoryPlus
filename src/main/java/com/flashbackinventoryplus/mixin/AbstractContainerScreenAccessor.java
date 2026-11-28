package com.flashbackinventoryplus.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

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
}
