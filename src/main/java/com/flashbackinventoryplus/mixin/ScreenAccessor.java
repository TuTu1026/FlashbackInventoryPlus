package com.flashbackinventoryplus.mixin;

import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.narration.NarratableEntry;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Exposes {@code Screen.addRenderableWidget} so the replay can append lectern buttons. */
@Mixin(Screen.class)
public interface ScreenAccessor {

    @Invoker("addRenderableWidget")
    <T extends GuiEventListener & Renderable & NarratableEntry> T flashbackinventoryplus$addRenderableWidget(T widget);

    @Invoker("removeWidget")
    void flashbackinventoryplus$removeWidget(GuiEventListener widget);
}
