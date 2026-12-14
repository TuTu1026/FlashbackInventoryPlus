package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.data.HudTextData;
import com.flashbackinventoryplus.mixin.ChatComponentAccessor;
import com.flashbackinventoryplus.mixin.GuiTitleAccessor;
import net.minecraft.client.GuiMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Samples everything the HUD draws above the hotbar: the action-bar line and the recent-chat block.
 *
 * <p>Read from {@code Gui}'s live fields, not from packets, so the recording follows whatever the
 * client actually displayed - a vanilla "build height limit" warning, a server actionbar message, a
 * mod calling {@code player.displayClientMessage(component, true)}, and the chat stack that vanilla
 * keeps for a couple of hundred ticks.</p>
 */
public final class HudTextCapture {

    /** Vanilla drops chat lines after 200 ticks; older ones are never drawn anyway. */
    private static final int CHAT_LIFETIME = 200;

    private HudTextCapture() {
    }

    public static HudTextData capture() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft.gui == null) {
                return HudTextData.EMPTY;
            }
            GuiTitleAccessor access = (GuiTitleAccessor) (Object) minecraft.gui;
            int now = access.flashbackinventoryplus$getTickCount();

            String overlay = "";
            int remaining = access.flashbackinventoryplus$getOverlayMessageTime();
            Component message = access.flashbackinventoryplus$getOverlayMessage();
            if (message != null && remaining > 0) {
                overlay = message.getString();
            }
            boolean animate = access.flashbackinventoryplus$getAnimateOverlayColor();

            List<HudTextData.ChatLine> chat = captureChat(minecraft, now);
            if (overlay.isEmpty() && chat.isEmpty()) {
                return HudTextData.EMPTY;
            }
            return new HudTextData(overlay, remaining, animate, chat);
        } catch (Throwable t) {
            return HudTextData.EMPTY;
        }
    }

    private static List<HudTextData.ChatLine> captureChat(Minecraft minecraft, int now) {
        List<HudTextData.ChatLine> lines = new ArrayList<>();
        try {
            if (minecraft.gui == null) {
                return lines;
            }
            List<GuiMessage> all = ((ChatComponentAccessor) minecraft.gui.getChat())
                    .flashbackinventoryplus$allMessages();
            if (all == null) {
                return lines;
            }
            for (GuiMessage entry : all) {
                if (entry == null || entry.content() == null) {
                    continue;
                }
                String text = entry.content().getString();
                if (text == null || text.isBlank()) {
                    continue;
                }
                int age = now - entry.addedTime();
                if (age > CHAT_LIFETIME) {
                    continue;
                }
                lines.add(new HudTextData.ChatLine(text, Math.max(0, age)));
            }
        } catch (Throwable ignored) {
            // a chat component we cannot read simply loses the chat part of the frame
        }
        return lines;
    }
}