package com.flashbackinventoryplus.replay;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

/**
 * Fallback host for container menus that have no vanilla screen class of their own (modded GUIs,
 * menus we know how to rebuild but whose Screen constructor we cannot call).
 * <p>
 * It reuses the real {@link AbstractContainerScreen} machinery, so slots, tooltips and JEI all
 * keep working; it just draws a flat translucent panel instead of a texture background, in line
 * with this mod's "no baked screenshots" rule.
 */
public class ReplayShimScreen extends AbstractContainerScreen<AbstractContainerMenu> {

    private static final int PANEL = 0xC0101010;
    private static final int BORDER = 0xFF3A3A3A;

    public ReplayShimScreen(AbstractContainerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        int x = this.leftPos;
        int y = this.topPos;
        int w = this.imageWidth;
        int h = this.imageHeight;
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, BORDER);
        graphics.fill(x, y, x + w, y + h, PANEL);
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        graphics.drawString(this.font, this.title, this.titleLabelX, this.titleLabelY, 0xFFE0E0E0, false);
    }
}
