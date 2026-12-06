package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.data.SlotData;
import com.flashbackinventoryplus.mixin.AbstractContainerMenuAccessor;
import com.flashbackinventoryplus.mixin.AbstractContainerScreenAccessor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MenuAccess;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Reads the live client menu: slot layout + contents, integer data slots, carried stack. */
public final class MenuCapture {

    public record Result(int menuId, String menuClass, List<SlotData> slots, int[] data, ItemStack carried,
                         int leftPos, int topPos, int imageWidth, int imageHeight) {
        public static final Result EMPTY = new Result(-1, "", List.of(), new int[0], ItemStack.EMPTY, 0, 0, 0, 0);
    }

    private MenuCapture() {
    }

    public static AbstractContainerMenu menuOf(Screen screen, LocalPlayer player) {
        // LecternScreen implements MenuAccess but NOT AbstractContainerScreen, so the container
        // check alone misses it and drops the lectern book slot / page state entirely.
        if (screen instanceof MenuAccess<?> access) {
            return access.getMenu();
        }
        if (screen instanceof InventoryScreen) {
            return player.inventoryMenu;
        }
        return null;
    }

    public static Result capture(Screen screen, LocalPlayer player) {
        AbstractContainerMenu menu = menuOf(screen, player);
        if (menu == null) {
            return Result.EMPTY;
        }
        List<SlotData> slots = new ArrayList<>(menu.slots.size());
        for (int i = 0; i < menu.slots.size(); i++) {
            Slot slot = menu.slots.get(i);
            ItemStack item = slot.getItem().copy();
            if (com.flashbackinventoryplus.config.PlusConfig.get().debugLog && !item.isEmpty()) {
                dumpComponents(i, item);
            }
            slots.add(new SlotData(i, slot.x, slot.y, item));
        }
        int[] data = readDataSlots(menu);
        ItemStack carried = menu.getCarried() == null ? ItemStack.EMPTY : menu.getCarried().copy();
        int left = 0;
        int top = 0;
        int imageWidth = 176;
        int imageHeight = 166;
        if (screen instanceof AbstractContainerScreen<?> containerScreen) {
            AbstractContainerScreenAccessor accessor = (AbstractContainerScreenAccessor) containerScreen;
            left = accessor.flashbackinventoryplus$leftPos();
            top = accessor.flashbackinventoryplus$topPos();
            imageWidth = accessor.flashbackinventoryplus$imageWidth();
            imageHeight = accessor.flashbackinventoryplus$imageHeight();
        }
        return new Result(menu.containerId, menu.getClass().getName(), slots, data, carried,
                left, top, imageWidth, imageHeight);
    }

    /** Reads the menu's synced integer data (furnace progress, anvil cost, enchant levels...). */
    private static int[] readDataSlots(AbstractContainerMenu menu) {
        List<DataSlot> list;
        try {
            list = ((AbstractContainerMenuAccessor) (Object) menu).flashbackinventoryplus$dataSlots();
        } catch (Throwable t) {
            return new int[0];
        }
        if (list == null) {
            return new int[0];
        }
        int[] out = new int[list.size()];
        for (int i = 0; i < out.length; i++) {
            try {
                DataSlot slot = list.get(i);
                out[i] = slot == null ? 0 : slot.get();
            } catch (Throwable ignored) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** Debug dump: which components a recorded stack actually carries (enchantment rows live there). */
    private static void dumpComponents(int index, ItemStack item) {
        try {
            var components = item.getComponents();
            StringBuilder keys = new StringBuilder();
            for (var type : components.keySet()) {
                if (keys.length() > 0) {
                    keys.append(',');
                }
                keys.append(type.toString());
            }
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] capture slot {} [{}] components: {} {}",
                    index, item.getItem().getDescription().getString(), keys,
                    com.flashbackinventoryplus.data.ItemDebug.enchantSummary(item));
        } catch (Throwable t) {
            com.flashbackinventoryplus.FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] component dump failed", t);
        }
    }

    /** Villager / wandering-trader offers with every field the trade list renders. */
    public static List<com.flashbackinventoryplus.data.OfferData> captureOffers(AbstractContainerMenu menu) {
        if (!(menu instanceof net.minecraft.world.inventory.MerchantMenu merchantMenu)) {
            return List.of();
        }
        List<com.flashbackinventoryplus.data.OfferData> out = new ArrayList<>();
        for (net.minecraft.world.item.trading.MerchantOffer offer : merchantMenu.getOffers()) {
            out.add(new com.flashbackinventoryplus.data.OfferData(
                    offer.getBaseCostA().copy(),
                    offer.getCostB().copy(),
                    offer.getResult().copy(),
                    offer.getUses(),
                    offer.getMaxUses(),
                    offer.getXp(),
                    offer.getPriceMultiplier(),
                    offer.getDemand(),
                    offer.getSpecialPriceDiff(),
                    offer.isOutOfStock()));
        }
        return out;
    }
}