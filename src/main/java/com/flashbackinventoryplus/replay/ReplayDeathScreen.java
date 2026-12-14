package com.flashbackinventoryplus.replay;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.network.chat.Component;

/**
 * The replay's death screen: the vanilla {@link DeathScreen} itself, so the look is exactly the real
 * one - red vignette, the death title, the recorded death message, the score line and the buttons.
 *
 * <p>Two things are swapped out, because this screen is painted inside a replay rather than opened as
 * the current screen:</p>
 * <ul>
 *   <li>The buttons are vanilla's own, but {@code mouseClicked}/{@code keyPressed} are overridden so
 *       no click or key ever reaches them - their actions ({@code respawn()}, disconnect) would
 *       desync the replay.</li>
 *   <li>{@code isPauseScreen} is false, so the replay's ticking never treats it as a pause menu.</li>
 * </ul>
 */
public class ReplayDeathScreen extends DeathScreen {

    private static ReplayDeathScreen instance;
    private static String instanceKey = "";

    private ReplayDeathScreen(Component causeOfDeath, boolean hardcore) {
        super(causeOfDeath, hardcore);
    }

    /** One instance per distinct death message, resized to the replay's GUI space before drawing. */
    public static ReplayDeathScreen get(Component causeOfDeath, boolean hardcore, int width, int height) {
        String key = (causeOfDeath == null ? "" : causeOfDeath.getString()) + "|" + hardcore;
        if (instance == null || !key.equals(instanceKey)) {
            instance = new ReplayDeathScreen(causeOfDeath, hardcore);
            instanceKey = key;
            instance.width = 0;
            instance.height = 0;
        }
        if (instance.width != width || instance.height != height) {
            instance.init(Minecraft.getInstance(), width, height);
        }
        return instance;
    }

    /**
     * Vanilla's own layout, then the vanilla buttons are made inert.
     *
     * <p>{@code super.init()} has to run: it is the method that fills {@code deathScore} (the
     * the localised "Score: N" line) and builds the buttons. Skipping it - as an earlier version did - left
     * {@code deathScore} null, and {@code DeathScreen.render} then threw
     * {@code NullPointerException} inside the HUD pass every single frame, which is why the replay
     * showed no death screen at all.</p>
     *
     * <p>Clicking cannot reach the buttons because {@code mouseClicked}/{@code keyPressed} are
     * overridden below, so their real actions (respawn / disconnect) never run.</p>
     */
    @Override
    protected void init() {
        super.init();
        // Vanilla keeps the buttons disabled for the first second and enables them from tick();
        // we never tick the screen, so replay the 20 ticks immediately to get the normal look.
        for (int i = 0; i < 21; i++) {
            this.tick();
        }
    }

    /**
     * Vanilla's own drawing - background, title, the recorded cause of death, the score - plus the
     * replay's recorded pointer on top (negative coordinates mean "no cursor known").
     */
    public void renderWithCursor(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        try {
            super.render(graphics, mouseX, mouseY, partialTick);
        } catch (Throwable t) {
            // Vanilla's death screen (or a mod hooking it) throwing must not take the frame down.
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn(
                    "[FlashbackInventory+] death screen render failed", t);
        }
        if (mouseX >= 0 && mouseY >= 0) {
            CursorRenderer.draw(graphics, mouseX, mouseY);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        // Enter / Tab must not reach the buttons either.
        return false;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
