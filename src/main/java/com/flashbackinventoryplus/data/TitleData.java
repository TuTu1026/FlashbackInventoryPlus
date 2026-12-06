package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * The client's {@code /title} overlay state at one tick: the main title, the subtitle, the three
 * timing values the server sent, and how much display time is left.
 *
 * <p>Vanilla keeps this in {@code Gui} as {@code title}/{@code subtitle}/{@code titleFadeInTime}
 * /{@code titleStayTime}/{@code titleFadeOutTime}/{@code titleTime}, where {@code titleTime} counts
 * <em>down</em> from {@code fadeIn + stay + fadeOut}. Recording the remaining time rather than an
 * age means the replay can jump anywhere in the timeline - including backwards - and still draw
 * exactly the frame the recording had.</p>
 */
public record TitleData(String title, String subtitle, int fadeIn, int stay, int fadeOut, int remaining) {

    private static final int MAX_TEXT = 2000;

    /** No title on screen (the common state). */
    public static final TitleData EMPTY = new TitleData("", "", 10, 70, 20, 0);

    public TitleData {
        title = clamp(title);
        subtitle = clamp(subtitle);
        fadeIn = Math.max(0, fadeIn);
        stay = Math.max(0, stay);
        fadeOut = Math.max(0, fadeOut);
        remaining = Math.max(0, remaining);
    }

    private static String clamp(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_TEXT ? text : text.substring(0, MAX_TEXT);
    }

    /** Vanilla only draws anything while the main title exists and time is left on the clock. */
    public boolean visible() {
        return !title.isEmpty() && remaining > 0;
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(title);
        buf.writeUtf(subtitle);
        buf.writeVarInt(fadeIn);
        buf.writeVarInt(stay);
        buf.writeVarInt(fadeOut);
        buf.writeVarInt(remaining);
    }

    public static TitleData read(RegistryFriendlyByteBuf buf) {
        String title = buf.readUtf(MAX_TEXT);
        String subtitle = buf.readUtf(MAX_TEXT);
        return new TitleData(title, subtitle, buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
    }
}
