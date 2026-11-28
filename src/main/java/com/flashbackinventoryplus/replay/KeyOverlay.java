package com.flashbackinventoryplus.replay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/** Bottom-right chips showing which keys were held while recording. */
public final class KeyOverlay {

    private KeyOverlay() {
    }

    public static void draw(GuiGraphics graphics, List<String> keys, int alpha) {
        if (keys == null || keys.isEmpty()) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Font font = minecraft.font;
        int screenWidth = minecraft.getWindow().getGuiScaledWidth();
        int screenHeight = minecraft.getWindow().getGuiScaledHeight();
        int a = Math.max(0, Math.min(255, alpha));
        int total = 0;
        for (String key : keys) {
            total += font.width(key) + 10;
        }
        int x = screenWidth - total - 8;
        int y = screenHeight - 22;
        int background = (Math.min(a, 120) << 24);
        int text = 0xFFFFFF | (a << 24);
        for (String key : keys) {
            int width = font.width(key) + 10;
            graphics.fill(x, y, x + width, y + 16, background);
            graphics.drawString(font, key, x + 5, y + 4, text, false);
            x += width;
        }
    }
}
