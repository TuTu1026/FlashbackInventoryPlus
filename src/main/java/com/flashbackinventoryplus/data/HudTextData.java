package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;

/**
 * Everything vanilla draws <em>above the hotbar</em> at one tick, apart from {@code /title}: the
 * action-bar overlay line ("Build height limit is 319", {@code /title ... actionbar}, any
 * {@code player.displayClientMessage(component, true)} from vanilla or a mod) and the recent-chat
 * stack.
 *
 * <p>Sampled from {@code Gui} rather than from packets on purpose: by the time a message reaches
 * {@code Gui} it has already been resolved, clamped and (for the action bar) given its 60-tick
 * countdown, so a per-tick snapshot reproduces exactly what the player saw, no matter which mod or
 * server produced it.</p>
 */
public record HudTextData(String overlay, int overlayRemaining, boolean overlayAnimate,
                          List<ChatLine> chat) {

    private static final int MAX_TEXT = 2000;
    private static final int MAX_CHAT = 200;

    /** One chat line, stored as its age in ticks so seeking anywhere in the timeline still works. */
    public record ChatLine(String text, int age) {

        public ChatLine {
            text = text == null ? "" : (text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT));
            age = Math.max(0, age);
        }
    }

    /** Nothing above the hotbar (the common state). */
    public static final HudTextData EMPTY = new HudTextData("", 0, false, List.of());

    public HudTextData {
        overlay = overlay == null ? "" : (overlay.length() <= MAX_TEXT ? overlay : overlay.substring(0, MAX_TEXT));
        overlayRemaining = Math.max(0, overlayRemaining);
        chat = chat == null ? List.of() : List.copyOf(chat.size() <= MAX_CHAT
                ? chat : new ArrayList<>(chat.subList(chat.size() - MAX_CHAT, chat.size())));
    }

    /** True when the action bar line would actually be drawn. */
    public boolean overlayVisible() {
        return !overlay.isEmpty() && overlayRemaining > 0;
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(overlay);
        buf.writeVarInt(overlayRemaining);
        buf.writeBoolean(overlayAnimate);
        buf.writeVarInt(chat.size());
        for (ChatLine line : chat) {
            buf.writeUtf(line.text());
            buf.writeVarInt(line.age());
        }
    }

    public static HudTextData read(RegistryFriendlyByteBuf buf) {
        String overlay = buf.readUtf(MAX_TEXT);
        int remaining = buf.readVarInt();
        boolean animate = buf.readBoolean();
        int count = buf.readVarInt();
        List<ChatLine> lines = new ArrayList<>(Math.min(count, MAX_CHAT));
        for (int i = 0; i < count; i++) {
            lines.add(new ChatLine(buf.readUtf(MAX_TEXT), buf.readVarInt()));
        }
        return new HudTextData(overlay, remaining, animate, lines);
    }
}