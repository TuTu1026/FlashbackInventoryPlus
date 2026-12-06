package com.flashbackinventoryplus.data;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** Debug-only: describes the enchantment holders a stack carries, to tell a bound enchantment
 *  (registry-resolved) apart from an unbound reference that the tooltip would skip. */
public final class ItemDebug {

    private ItemDebug() {
    }

    public static String enchantSummary(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return "ench=empty";
        }
        StringBuilder out = new StringBuilder();
        appendEnchantments(out, "ench", stack.getEnchantments());
        ItemEnchantments stored = stack.getComponents().get(DataComponents.STORED_ENCHANTMENTS);
        appendEnchantments(out, "stored", stored);
        return out.toString();
    }

    private static void appendEnchantments(StringBuilder out, String tag, ItemEnchantments ench) {
        if (ench == null || ench.isEmpty()) {
            return;
        }
        out.append(out.length() > 0 ? " " : "").append(tag).append('[');
        boolean first = true;
        for (var entry : ench.entrySet()) {
            if (!first) {
                out.append(';');
            }
            first = false;
            var holder = entry.getKey();
            boolean valueOk;
            try {
                valueOk = holder.value() != null;
            } catch (Throwable t) {
                valueOk = false;
            }
            out.append(holder.isBound() ? String.valueOf(holder.unwrapKey().orElse(null)) : "UNBOUND")
                    .append(valueOk ? "" : "?VALUE_NULL")
                    .append('=').append(entry.getIntValue());
        }
        out.append(']');
        try {
            java.lang.reflect.Field f = ItemEnchantments.class.getDeclaredField("showInTooltip");
            f.setAccessible(true);
            out.append(" showTip=").append(f.getBoolean(ench));
        } catch (Throwable ignored) {
            // field may differ on other mappings
        }
    }
}
