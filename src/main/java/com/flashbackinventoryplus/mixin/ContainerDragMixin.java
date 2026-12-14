package com.flashbackinventoryplus.mixin;

import com.flashbackinventoryplus.record.DragCapture;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Captures the cursor sweep of a drag-split on the client.
 *
 * <p>The hook lives on the screen, not on {@code AbstractContainerMenu}: in 1.21.1 the screen
 * accumulates the touched slots in {@code quickCraftSlots} while the mouse is down and only hands
 * them to the menu on release, and the menu is also reachable from the integrated server thread.
 * Watching the screen keeps the whole capture on the render thread and sees every intermediate
 * step.</p>
 */
@Mixin(AbstractContainerScreen.class)
public class ContainerDragMixin {

    /** A drag starts here: vanilla flags {@code isQuickCrafting} before it returns. */
    @Inject(method = "mouseClicked", at = @At("TAIL"))
    private void flashbackinventoryplus$dragBegin(double mouseX, double mouseY, int button,
                                                  CallbackInfoReturnable<Boolean> cir) {
        AbstractContainerScreenAccessor access = (AbstractContainerScreenAccessor) (Object) this;
        if (!access.flashbackinventoryplus$isQuickCrafting()) {
            return;
        }
        int carried = 0;
        try {
            carried = ((AbstractContainerScreen<?>) (Object) this).getMenu().getCarried().getCount();
        } catch (Throwable ignored) {
            // a screen without a menu never drag-splits; the count is only cosmetic
        }
        DragCapture.begin(carried, access.flashbackinventoryplus$quickCraftingType());
    }

    /** Every newly touched slot shows up here, before vanilla forwards anything to the menu. */
    @Inject(method = "mouseDragged", at = @At("TAIL"))
    private void flashbackinventoryplus$dragSweep(double mouseX, double mouseY, int button,
                                                  double dragX, double dragY,
                                                  CallbackInfoReturnable<Boolean> cir) {
        AbstractContainerScreenAccessor access = (AbstractContainerScreenAccessor) (Object) this;
        if (!access.flashbackinventoryplus$isQuickCrafting()) {
            return;
        }
        Set<Slot> sweeping = access.flashbackinventoryplus$quickCraftSlots();
        if (sweeping == null || sweeping.isEmpty()) {
            return;
        }
        int[] indices = new int[sweeping.size()];
        int count = 0;
        for (Slot slot : sweeping) {
            if (count >= indices.length) {
                break;
            }
            indices[count++] = slot.index;
        }
        DragCapture.sync(indices);
    }

    /** Releasing the button ends the sweep; vanilla clears its set right after this point. */
    @Inject(method = "mouseReleased", at = @At("HEAD"))
    private void flashbackinventoryplus$dragEnd(double mouseX, double mouseY, int button,
                                                CallbackInfoReturnable<Boolean> cir) {
        DragCapture.release();
    }
}