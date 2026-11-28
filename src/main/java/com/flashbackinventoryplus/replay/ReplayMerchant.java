package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.data.OfferData;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.ItemCost;
import net.minecraft.world.item.trading.Merchant;
import net.minecraft.world.item.trading.MerchantOffer;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.inventory.MerchantMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A stand-in villager whose offer list was captured during recording, so MerchantScreen renders
 * the exact trade rows (inputs, outputs, uses/maxUses, price modifiers, sold-out state).
 */
public final class ReplayMerchant implements Merchant {

    private final MerchantOffers offers;
    private Player tradingPlayer;
    private int xp;

    private ReplayMerchant(MerchantOffers offers) {
        this.offers = offers;
    }

    public static MerchantMenu buildMenu(int id, Inventory inventory, List<OfferData> data) {
        List<MerchantOffer> rebuilt = new ArrayList<>(data.size());
        for (OfferData o : data) {
            ItemCost costA = toCost(o.costA());
            Optional<ItemCost> costB = o.costB() == null || o.costB().isEmpty()
                    ? Optional.empty()
                    : Optional.of(toCost(o.costB()));
            if (costA == null) {
                continue;
            }
            MerchantOffer offer = new MerchantOffer(costA, costB, o.result(), o.uses(), o.maxUses(),
                    o.xp(), o.priceMultiplier(), o.demand());
            try {
                offer.setSpecialPriceDiff(o.specialPrice());
            } catch (Throwable ignored) {
                // older/newer offer shapes may not accept a price diff
            }
            if (o.outOfStock()) {
                try {
                    offer.setToOutOfStock();
                } catch (Throwable ignored) {
                    // out-of-stock marker is cosmetic only
                }
            }
            rebuilt.add(offer);
        }
        MerchantOffers offers = new MerchantOffers();
        offers.addAll(rebuilt);
        ReplayMerchant merchant = new ReplayMerchant(offers);
        return new MerchantMenu(id, inventory, merchant);
    }

    /** 1.21 trades are defined by an {@link ItemCost} (item + count), not by an ItemStack. */
    private static ItemCost toCost(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return new ItemCost(stack.getItem(), Math.max(1, stack.getCount()));
    }

    @Override
    public void setTradingPlayer(Player player) {
        this.tradingPlayer = player;
    }

    @Override
    public Player getTradingPlayer() {
        return tradingPlayer;
    }

    @Override
    public MerchantOffers getOffers() {
        return offers;
    }

    @Override
    public void overrideOffers(MerchantOffers offers) {
        // fixed list, deliberately ignored
    }

    @Override
    public void notifyTrade(MerchantOffer offer) {
        offer.increaseUses();
    }

    @Override
    public void notifyTradeUpdated(ItemStack stack) {
    }

    @Override
    public int getVillagerXp() {
        return xp;
    }

    @Override
    public void overrideXp(int xp) {
        this.xp = xp;
    }

    @Override
    public boolean showProgressBar() {
        return false;
    }

    @Override
    public boolean canRestock() {
        return false;
    }

    @Override
    public SoundEvent getNotifyTradeSound() {
        return SoundEvents.VILLAGER_YES;
    }

    @Override
    public boolean isClientSide() {
        return true;
    }
}
