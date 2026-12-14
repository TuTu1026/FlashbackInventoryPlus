package com.flashbackinventoryplus.mixin;

import net.minecraft.client.GuiMessage;
import net.minecraft.client.gui.components.ChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.List;

/**
 * Access to the chat history list, so a replay can put the recorded lines back and let vanilla draw
 * them (background box, wrapping, fade and all) through {@code ChatComponent.render}.
 *
 * <p>Flashback does not record chat at all - its jar has no chat action - so without this the
 * recent-messages block above the hotbar is simply empty during replay.</p>
 */
@Mixin(ChatComponent.class)
public interface ChatComponentAccessor {

    /** The un-wrapped message list; {@code refreshTrimmedMessages} turns it into drawn lines. */
    @Accessor("allMessages")
    List<GuiMessage> flashbackinventoryplus$allMessages();

    /** Re-wraps {@code allMessages} into the trimmed line list that is actually rendered. */
    @Invoker("refreshTrimmedMessages")
    void flashbackinventoryplus$refreshTrimmedMessages();
}