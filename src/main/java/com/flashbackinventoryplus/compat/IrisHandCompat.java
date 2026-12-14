package com.flashbackinventoryplus.compat;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.mixin.GameRendererHandAccessor;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.Set;

/**
 * Makes Iris' own first-person hand pass work inside a Flashback replay.
 *
 * <p>With a shaderpack active Iris takes the hand away from vanilla: its
 * {@code MixinGameRenderer} cancels the {@code ItemInHandRenderer.renderHandsWithItems} call inside
 * {@code GameRenderer.renderItemInHand} and re-issues it from {@code HandRenderer.renderSolid} /
 * {@code renderTranslucent}, so the hand can be drawn with the pack's hand programs. Three things in
 * that path do not survive a replay:</p>
 *
 * <ol>
 *   <li>{@code HandRenderer.canRender} requires {@code gameMode.getPlayerMode() != SPECTATOR}.
 *       Flashback patches exactly that test - but only at the call site inside {@code GameRenderer}
 *       (its {@code getPlayerMode} wrap). Iris calls {@code getPlayerMode()} from its own class, so
 *       it still sees SPECTATOR and refuses to draw the hand at all. Vanilla keeps working, which is
 *       why the hand is invisible only once shaders are on.</li>
 *   <li>Iris re-issues the call with {@code Minecraft.player} (the replay viewer stand-in) instead of
 *       the player being spectated; Flashback's own argument swap only covers the vanilla call site.
 *       Even with the gate bypassed, the recorded hand would not be drawn.</li>
 *   <li>Iris asks the item renderer for a {@code LocalPlayer}, while Flashback's replay hands need
 *       an {@code AbstractClientPlayer} (that is what its {@code flashback$renderHandsWithItems}
 *       takes - not {@code Player}, which is a common mix-up: {@code Player} is
 *       {@code class_1657}, {@code AbstractClientPlayer} is {@code class_742}).</li>
 * </ol>
 *
 * <p>Fixed here: {@link #allowReplayHand()} re-runs Iris' remaining checks minus the spectator one,
 * {@link #renderSpectatedHands} routes the draw through Flashback's own replay hand renderer, and
 * {@link #spectatedHandTranslucent} makes the solid/translucent split look at the recorded player.
 * Every step degrades to "let vanilla draw" when a piece is missing, so a wrong assumption can never
 * remove the hand.</p>
 */
public final class IrisHandCompat {

    /** Flashback's {@code ItemInHandRendererExt#flashback$renderHandsWithItems}, reached reflectively. */
    private static Method spectatedHandRenderer;
    private static boolean spectatedLookupDone;

    /** Iris' {@code Iris.isPackInUseQuick()}, only used for diagnostics. */
    private static Method irisPackInUse;
    private static boolean irisPackLookupDone;

    private static boolean loggedGate;
    private static boolean loggedPlayer;
    private static boolean loggedFailure;

    /** Guards against Flashback's hand renderer ever calling back into the vanilla method we hook. */
    private static boolean renderingSpectatedHand;

    private IrisHandCompat() {
    }

    // ------------------------------------------------------------------ gate (canRender)

    /**
     * True when Iris' {@code canRender} failed only because a replay viewer is in spectator mode and
     * the hand should be drawn anyway. Every other Iris condition is re-checked, including
     * {@code GameRenderer.renderHand} (false during the spyglass zoom pass) so the zoom view stays
     * hand-free.
     */
    public static boolean allowReplayHand() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.level == null || minecraft.player == null) {
            return false;
        }
        if (!FlashbackBridge.isInReplay()) {
            return false;
        }
        if (minecraft.options == null || minecraft.options.hideGui) {
            return false;
        }
        if (!minecraft.options.getCameraType().isFirstPerson()) {
            return false;
        }
        GameRenderer renderer = minecraft.gameRenderer;
        if (!(renderer instanceof GameRendererHandAccessor accessor)) {
            return false;
        }
        if (!accessor.flashbackinventoryplus$getRenderHand()) {
            return false;
        }
        Camera camera = renderer.getMainCamera();
        if (camera == null || camera.isDetached()) {
            return false;
        }
        if (!(camera.getEntity() instanceof Player)) {
            return false;
        }
        // Not optional: Iris draws the hand into a buffer it wraps with
        // {@code getUnflushableWrapper()} and only flushes from its own hand pass. When no pack is in
        // use, that pass returns right after canRender without flushing anything, so forcing canRender
        // to true hands the vertex batch to a buffer nobody ever draws - the hand disappears entirely.
        // Only override the gate when Iris is really going to finish the job.
        if (!Boolean.TRUE.equals(irisPackInUse())) {
            return false;
        }
        if (camera.getEntity() instanceof LivingEntity living
                && (living.isInvisible() || living.isSleeping())) {
            return false;
        }
        if (!loggedGate) {
            loggedGate = true;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] iris hand: spectator gate bypassed for the replay camera "
                            + "({} in first person, shaderPackInUse={})",
                    camera.getEntity().getName().getString(), irisPackInUse());
        }
        return true;
    }

    // ------------------------------------------------------------------ render (spectated player)

    /**
     * Draws the hand of the player Flashback is spectating, exactly like Flashback's own redirect on
     * the vanilla path does.
     *
     * @return true when the hands were drawn here and the caller's vanilla call must be skipped
     */
    public static boolean renderSpectatedHands(ItemInHandRenderer renderer, float partialTick,
                                               PoseStack pose, MultiBufferSource.BufferSource buffer,
                                               int light) {
        if (renderer == null || !FlashbackBridge.isInReplay() || renderingSpectatedHand) {
            return false;
        }
        // Flashback's hand renderer needs an AbstractClientPlayer; that is also the only kind of
        // entity a replay camera can be riding while hands are expected.
        if (!(FlashbackBridge.spectatingPlayer() instanceof AbstractClientPlayer spectated)) {
            return false;
        }
        Method method = spectatedHandRenderer(spectated);
        renderingSpectatedHand = true;
        try {
            if (method != null) {
                // (float partialTick, PoseStack, BufferSource, AbstractClientPlayer, int light, Set skip)
                method.invoke(renderer, partialTick, pose, buffer, spectated, light, null);
                if (!loggedPlayer) {
                    loggedPlayer = true;
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] iris hand: drawing the recorded hand of {} "
                                    + "(main=[{}], off=[{}], shaderPackInUse={})",
                            spectated.getName().getString(),
                            spectated.getItemBySlot(EquipmentSlot.MAINHAND).getHoverName().getString(),
                            spectated.getItemBySlot(EquipmentSlot.OFFHAND).getHoverName().getString(),
                            irisPackInUse());
                }
                return true;
            }
            return borrowHands(renderer, partialTick, pose, buffer, light, spectated);
        } catch (Throwable t) {
            spectatedHandRenderer = null;
            if (!loggedFailure) {
                loggedFailure = true;
                FlashbackInventoryPlus.LOGGER.warn(
                        "[FlashbackInventory+] iris hand: recording hand renderer failed, "
                                + "falling back to borrowed hands", t);
            }
            return false;
        } finally {
            renderingSpectatedHand = false;
        }
    }

    /**
     * Last-resort path for when Flashback's replay hand renderer is not reachable (renamed upstream
     * method, unexpected signature): lend the recorded player's held items to the viewer, draw with
     * vanilla, then put them back. The swing animation is the viewer's, but the hand and the item in
     * it are the recorded ones instead of an empty hand.
     */
    private static boolean borrowHands(ItemInHandRenderer renderer, float partialTick, PoseStack pose,
                                       MultiBufferSource.BufferSource buffer, int light,
                                       AbstractClientPlayer spectated) {
        LocalPlayer viewer = Minecraft.getInstance().player;
        if (viewer == null) {
            return false;
        }
        ItemStack originalMain = viewer.getItemBySlot(EquipmentSlot.MAINHAND);
        ItemStack originalOff = viewer.getItemBySlot(EquipmentSlot.OFFHAND);
        try {
            viewer.setItemSlot(EquipmentSlot.MAINHAND,
                    spectated.getItemBySlot(EquipmentSlot.MAINHAND).copy());
            viewer.setItemSlot(EquipmentSlot.OFFHAND,
                    spectated.getItemBySlot(EquipmentSlot.OFFHAND).copy());
            // Re-enters our own injection, which sees the guard and lets vanilla run.
            renderer.renderHandsWithItems(partialTick, pose, buffer, viewer, light);
            if (!loggedFailure) {
                loggedFailure = true;
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] iris hand: borrowed the recorded hands "
                                + "(Flashback hand renderer unavailable)");
            }
            return true;
        } finally {
            viewer.setItemSlot(EquipmentSlot.MAINHAND, originalMain);
            viewer.setItemSlot(EquipmentSlot.OFFHAND, originalOff);
        }
    }

    // ------------------------------------------------------------------ translucency

    /**
     * Iris decides which arm belongs to the translucent pass by looking at
     * {@code Minecraft.player}'s held item. In a replay that is the viewer, so a recorded translucent
     * block (glass, ice, ...) would be drawn in the solid pass. Returns {@code null} when the vanilla
     * rule should be used.
     */
    public static Boolean spectatedHandTranslucent(InteractionHand hand) {
        if (hand == null || !FlashbackBridge.isInReplay()) {
            return null;
        }
        if (!(FlashbackBridge.spectatingPlayer() instanceof Player spectating)) {
            return null;
        }
        ItemStack stack = spectating.getItemBySlot(
                hand == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
        if (!(stack.getItem() instanceof BlockItem blockItem)) {
            return Boolean.FALSE;
        }
        return ItemBlockRenderTypes.getChunkRenderType(blockItem.getBlock().defaultBlockState())
                == RenderType.translucent();
    }

    // ------------------------------------------------------------------ plumbing

    /**
     * Flashback adds {@code flashback$renderHandsWithItems} to {@link ItemInHandRenderer} through its
     * own mixin, so the method only exists at runtime and only with a parameter type we cannot import.
     * Look it up by name and shape once, then reuse it; {@code null} means "use the fallback".
     */
    private static Method spectatedHandRenderer(AbstractClientPlayer player) {
        if (!spectatedLookupDone) {
            spectatedLookupDone = true;
            for (Method candidate : ItemInHandRenderer.class.getMethods()) {
                if (!candidate.getName().equals("flashback$renderHandsWithItems")) {
                    continue;
                }
                Class<?>[] parameters = candidate.getParameterTypes();
                if (parameters.length == 6
                        && parameters[1] == PoseStack.class
                        && parameters[2] == MultiBufferSource.BufferSource.class
                        && parameters[4] == int.class
                        && parameters[5] == Set.class) {
                    spectatedHandRenderer = candidate;
                    break;
                }
            }
            if (spectatedHandRenderer == null) {
                FlashbackInventoryPlus.LOGGER.warn(
                        "[FlashbackInventory+] iris hand: Flashback's replay hand renderer was not "
                                + "found on ItemInHandRenderer; using borrowed hands instead");
            }
        }
        if (spectatedHandRenderer == null) {
            return null;
        }
        if (!spectatedHandRenderer.getParameterTypes()[3].isInstance(player)) {
            return null;
        }
        return spectatedHandRenderer;
    }

    /** Diagnostics only: whether Iris currently has a shaderpack pipeline at all. */
    private static Boolean irisPackInUse() {
        if (!irisPackLookupDone) {
            irisPackLookupDone = true;
            try {
                irisPackInUse = Class.forName("net.irisshaders.iris.Iris").getMethod("isPackInUseQuick");
            } catch (Throwable ignored) {
                irisPackInUse = null;
            }
        }
        if (irisPackInUse == null) {
            return null;
        }
        try {
            return (Boolean) irisPackInUse.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}