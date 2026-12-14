package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.data.OfferData;
import com.flashbackinventoryplus.data.SlotData;
import com.flashbackinventoryplus.record.StateCapture;
import com.flashbackinventoryplus.store.GuiState;
import com.flashbackinventoryplus.store.ReplayGuiStore;
import net.minecraft.world.entity.player.Player;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.AnvilScreen;
import net.minecraft.client.gui.screens.inventory.BeaconScreen;
import net.minecraft.client.gui.screens.inventory.BlastFurnaceScreen;
import net.minecraft.client.gui.screens.inventory.BrewingStandScreen;
import net.minecraft.client.gui.screens.inventory.CartographyTableScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.gui.screens.inventory.CrafterScreen;
import net.minecraft.client.gui.screens.inventory.CraftingScreen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.DispenserScreen;
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen;
import net.minecraft.client.gui.screens.inventory.FurnaceScreen;
import net.minecraft.client.gui.screens.inventory.GrindstoneScreen;
import net.minecraft.client.gui.screens.inventory.HopperScreen;
import net.minecraft.client.gui.screens.inventory.HorseInventoryScreen;
import net.minecraft.client.gui.screens.inventory.LecternScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.LoomScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.gui.screens.inventory.ShulkerBoxScreen;
import net.minecraft.client.gui.screens.inventory.SmithingScreen;
import net.minecraft.client.gui.screens.inventory.SmokerScreen;
import net.minecraft.client.gui.screens.inventory.StonecutterScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AnvilMenu;
import net.minecraft.world.inventory.BeaconMenu;
import net.minecraft.world.inventory.BlastFurnaceMenu;
import net.minecraft.world.inventory.BrewingStandMenu;
import net.minecraft.world.inventory.CartographyTableMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.CrafterMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.DispenserMenu;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.GrindstoneMenu;
import net.minecraft.world.inventory.HopperMenu;
import net.minecraft.world.inventory.HorseInventoryMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.client.Minecraft;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

/**
 * Rebuilds the real client Screen that was open while recording, with a real menu whose slots
 * carry the recorded items.
 * <p>
 * The whole point of re-opening the genuine screen (instead of painting a texture of it) is that
 * every plugin attached to it comes back by itself: JEI panels, AppleSkin tooltips, the vanilla
 * recipe book, creative-inventory tabs, the paper doll that follows the mouse.
 */
public final class ReplayScreenFactory {

    public record Built(Screen screen, AbstractContainerMenu menu, String note) {
    }

    private ReplayScreenFactory() {
    }

    public static Built build(GuiState state, LocalPlayer player) {
        Inventory inventory = player.getInventory();
        Class<?> menuType = resolve(state.menuClass);
        Class<?> screenType = resolve(state.screenClass);
        int containerSize = Math.max(0, state.slots.size() - 36);

        // The death screen belongs to ReplayGuiController.drawDeathScreen, which knows the recorded
        // cause of death. Rebuilding it generically here produced a DeathScreen whose constructor
        // argument was the captured screen *title* ("You died!"), so that text showed up as the cause
        // line as well. Declining the rebuild hands the screen back to the dedicated path.
        if (screenType == net.minecraft.client.gui.screens.DeathScreen.class) {
            return new Built(null, null, "death-screen");
        }

        SimpleContainer container = new SimpleContainer(Math.max(1, containerSize));
        for (SlotData slot : state.slots) {
            if (slot.index() < containerSize) {
                container.setItem(slot.index(), slot.stack().copy());
            }
        }
        SimpleContainerDataHolder data = new SimpleContainerDataHolder(state.data);

        AbstractContainerMenu menu = buildMenu(menuType, player, inventory, container, containerSize, data, state);
        // Mods are open-ended, so a hand-written dispatch can never cover them. When the recorded
        // menu class is unknown (or the vanilla dispatch declined it), let the generic builder try:
        // it fills a constructor purely by parameter type, which is enough to make the mod's own
        // screen accept the menu it expects.
        String modNote = "";
        if (menu == null) {
            ModScreenCompat.Context context = new ModScreenCompat.Context(
                    player, inventory, container, containerSize, data, state, state.title, null);
            AbstractContainerMenu generic = ModScreenCompat.buildMenu(state.menuClass, context);
            if (generic != null) {
                menu = generic;
                modNote = " (generic menu)";
            }
        }
        if (menu != null) {
            applySlots(menu, state);
            applyData(menu, state);
        }

        Screen screen = buildScreen(screenType, state.screenClass, menu, player, inventory, state.title, state);
        if (screen == null) {
            // Last resort before the shim: open the recorded mod screen class itself.
            ModScreenCompat.Context context = new ModScreenCompat.Context(
                    player, inventory, container, containerSize, data, state, state.title, menu);
            screen = ModScreenCompat.buildScreen(state.screenClass, context);
        }
        if (screen == null) {
            if (menu != null) {
                screen = new ReplayShimScreen(menu, inventory, Component.literal(state.title));
            } else if (screenType == ChatScreen.class) {
                screen = new ChatScreen("");
            }
        }
        if (screen == null) {
            return new Built(null, menu, "no-screen: " + simpleName(state.screenClass));
        }

        // Generic restore: screen fields, widget fields, menu fields (recipe book, search text,
        // scroll offsets, selected tab, enchant clues, crafter masks, ...).
        for (com.flashbackinventoryplus.data.FieldEntry entry : state.fields.values()) {
            StateCapture.apply(screen, menu, entry);
        }
        return new Built(screen, menu, "ok" + modNote);
    }

    // ------------------------------------------------------------------ menus

    /**
     * Dispatches by {@link Class} identity, never by name strings: the recorded name is the runtime
     * (intermediary) name such as {@code net.minecraft.class_408}, while our own literals get
     * remapped to exactly the same name at build time, so {@code screenType == CraftingScreen.class}
     * holds at runtime. Comparing strings to Mojang names silently never matched.
     */
    private static AbstractContainerMenu buildMenu(Class<?> menuType, LocalPlayer player, Inventory inv,
                                                   SimpleContainer container, int containerSize,
                                                   SimpleContainerDataHolder data, GuiState state) {
        if (menuType == null) {
            return null;
        }
        try {
            if (menuType == InventoryMenu.class) {
                return player.inventoryMenu;
            }
            if (menuType == ChestMenu.class) {
                int rows = Math.max(1, Math.min(6, (containerSize + 8) / 9));
                MenuType<ChestMenu> type = switch (rows) {
                    case 1 -> MenuType.GENERIC_9x1;
                    case 2 -> MenuType.GENERIC_9x2;
                    case 3 -> MenuType.GENERIC_9x3;
                    case 4 -> MenuType.GENERIC_9x4;
                    case 5 -> MenuType.GENERIC_9x5;
                    default -> MenuType.GENERIC_9x6;
                };
                return new ChestMenu(type, 0, inv, container, rows);
            }
            if (menuType == CraftingMenu.class) {
                return new CraftingMenu(0, inv);
            }
            if (menuType == FurnaceMenu.class) {
                return new FurnaceMenu(0, inv);
            }
            if (menuType == SmokerMenu.class) {
                return new SmokerMenu(0, inv);
            }
            if (menuType == BlastFurnaceMenu.class) {
                return new BlastFurnaceMenu(0, inv);
            }
            if (menuType == BrewingStandMenu.class) {
                return new BrewingStandMenu(0, inv);
            }
            if (menuType == EnchantmentMenu.class) {
                return new EnchantmentMenu(0, inv);
            }
            if (menuType == AnvilMenu.class) {
                return new AnvilMenu(0, inv);
            }
            // The second constructor parameter is the player inventory (the one-slot payment
            // container is created internally by the menu itself). Passing a fabricated empty
            // container here leaves every inventory slot bound to an empty container, which is
            // why the recorded player items were invisible behind the beacon screen.
            if (menuType == BeaconMenu.class) {
                return new BeaconMenu(0, inv, data, net.minecraft.world.inventory.ContainerLevelAccess.NULL);
            }
            if (menuType == GrindstoneMenu.class) {
                return new GrindstoneMenu(0, inv);
            }
            if (menuType == CartographyTableMenu.class) {
                return new CartographyTableMenu(0, inv);
            }
            if (menuType == LoomMenu.class) {
                return new LoomMenu(0, inv);
            }
            if (menuType == SmithingMenu.class) {
                return new SmithingMenu(0, inv);
            }
            if (menuType == StonecutterMenu.class) {
                return new StonecutterMenu(0, inv);
            }
            if (menuType == DispenserMenu.class) {
                return new DispenserMenu(0, inv);
            }
            if (menuType == HopperMenu.class) {
                return new HopperMenu(0, inv);
            }
            if (menuType == ShulkerBoxMenu.class) {
                return new ShulkerBoxMenu(0, inv);
            }
            if (menuType == CrafterMenu.class) {
                return new CrafterMenu(0, inv);
            }
            if (menuType == HorseInventoryMenu.class) {
                AbstractHorse horse = resolveHorse(player, state);
                int cols = state.fieldInt("menu.__columns", 0);
                SimpleContainer horseContainer = new SimpleContainer(Math.max(2, cols * 3 + 2));
                return new HorseInventoryMenu(0, inv, horseContainer, horse, cols);
            }
            if (menuType == net.minecraft.world.inventory.MerchantMenu.class) {
                return ReplayMerchant.buildMenu(0, inv, state.offers);
            }
            return null;
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] menu rebuild failed for {}",
                    simpleName(state.menuClass), t);
            return null;
        }
    }

    /** Writes the recorded stack of every slot into the rebuilt menu (also used per tick). */
    public static void applySlots(AbstractContainerMenu menu, GuiState state) {
        int limit = Math.min(menu.slots.size(), state.slots.size());
        for (int i = 0; i < limit; i++) {
            Slot slot = menu.slots.get(i);
            ItemStack stack = state.slots.get(i).stack();
            try {
                if (com.flashbackinventoryplus.config.PlusConfig.get().debugLog && !stack.isEmpty()) {
                    dumpReplayComponents(i, stack);
                }
                restoreEnchantmentTooltips(stack);
                if (!slot.mayPlace(stack)) {
                    // Read-only slots (result, enchanted book preview) still need the visual item.
                    slot.container.setItem(slot.getContainerSlot(), stack.copy());
                } else {
                    slot.set(stack.copy());
                }
            } catch (Throwable ignored) {
                // a mod slot that refuses writes must not break the whole GUI
            }
        }
        // The stack the player was dragging. Vanilla draws it from the menu's carried stack, so a
        // rebuilt menu without this shows an empty hand while the cursor hovers a slot: the whole
        // "the item I'm dragging is invisible" symptom.
        try {
            ItemStack carried = state.carried == null ? ItemStack.EMPTY : state.carried.copy();
            restoreEnchantmentTooltips(carried);
            menu.setCarried(carried);
        } catch (Throwable ignored) {
            // a menu that refuses the client-side carried write - nothing to draw then
        }
    }

    /**
     * Round-trip through Flashback's action bytebuf can leave enchantment holders registry-unresolved
     * or the {@code showInTooltip} flag off, which makes vanilla's tooltip skip every enchantment
     * line even though the entries survived. Re-resolve holders against the live client registry and
     * force the tooltip flag on before the rebuilt menu hands the stack to a hover tooltip.
     */
    private static void restoreEnchantmentTooltips(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return;
        }
        rebuildEnch(stack, DataComponents.ENCHANTMENTS);
        rebuildEnch(stack, DataComponents.STORED_ENCHANTMENTS);
    }

    private static void rebuildEnch(ItemStack stack, DataComponentType<ItemEnchantments> type) {
        ItemEnchantments ench = stack.getComponents().get(type);
        if (ench == null || ench.isEmpty()) {
            return;
        }
        try {
            Registry<Enchantment> reg = Minecraft.getInstance().level.registryAccess()
                    .registryOrThrow(Registries.ENCHANTMENT);
            Object2IntOpenHashMap<Holder<Enchantment>> map = new Object2IntOpenHashMap<>();
            for (var entry : ench.entrySet()) {
                Holder<Enchantment> holder = entry.getKey();
                Holder<Enchantment> resolved = holder;
                var ref = holder.unwrapKey().flatMap(reg::getHolder);
                if (ref.isPresent()) {
                    resolved = ref.get();
                }
                map.put(resolved, entry.getIntValue());
            }
            var ctor = ItemEnchantments.class.getDeclaredConstructor(
                    Object2IntOpenHashMap.class, boolean.class);
            ctor.setAccessible(true);
            stack.set(type, (ItemEnchantments) ctor.newInstance(map, true));
        } catch (Throwable ignored) {
            // keep the decoded component unchanged if a resolution step fails
        }
    }

    /**
     * Rebuilds the stonecutter middle recipe column from the recorded result stacks (synthetic slots
     * index &gt;= 1000). The replay world's recipe manager may not reproduce the same list, so the
     * recorded results are turned back into lightweight recipe holders instead of being recomputed.
     */
    public static void applyStonecutterRecipes(StonecutterMenu menu, GuiState state) {
        try {
            java.util.List<net.minecraft.world.item.crafting.RecipeHolder<net.minecraft.world.item.crafting.StonecutterRecipe>> recipes =
                    new java.util.ArrayList<>();
            int i = 0;
            for (SlotData slot : state.slots) {
                if (slot.index() < 1000) {
                    continue;
                }
                ItemStack result = slot.stack();
                if (result.isEmpty()) {
                    continue;
                }
                net.minecraft.world.item.crafting.StonecutterRecipe recipe =
                        new net.minecraft.world.item.crafting.StonecutterRecipe(
                                "", net.minecraft.world.item.crafting.Ingredient.EMPTY, result.copy());
                recipes.add(new net.minecraft.world.item.crafting.RecipeHolder<>(
                        FlashbackInventoryPlus.id("stonecut/" + i), recipe));
                i++;
            }
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] stonecutter recorded recipes: {} (state.slots={} synthetic={})",
                    recipes.size(), state.slots.size(),
                    (int) state.slots.stream().filter(s -> s.index() >= 1000).count());
            // Only overwrite the menu list when the recording carried synthetic results. When there
            // are none, leave whatever slotsChanged recomputed from the replay world's recipe manager
            // untouched - replacing it with an empty list would wipe that recomputed column.
            java.lang.reflect.Field recipesField = null;
            for (java.lang.reflect.Field f : StonecutterMenu.class.getDeclaredFields()) {
                if (java.util.List.class.isAssignableFrom(f.getType())) {
                    recipesField = f;
                    break;
                }
            }
            if (!recipes.isEmpty() && recipesField != null) {
                recipesField.setAccessible(true);
                recipesField.set(menu, recipes);
            }
            menu.setData(0, state.fieldInt("menu.__stonecutIndex", 0));
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] stonecutter recipe restore failed", t);
        }
    }

    /** Debug dump: components surviving the round trip into the rebuilt menu. */
    private static void dumpReplayComponents(int index, ItemStack stack) {
        try {
            var components = stack.getComponents();
            StringBuilder keys = new StringBuilder();
            for (var type : components.keySet()) {
                if (keys.length() > 0) {
                    keys.append(',');
                }
                keys.append(type.toString());
            }
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] replay slot {} [{}] components: {} {}",
                    index, stack.getItem().getDescription().getString(), keys,
                    com.flashbackinventoryplus.data.ItemDebug.enchantSummary(stack));
        } catch (Throwable ignored) {
            // debug only
        }
    }

    /** Re-applies the recorded screen/widget/menu fields (called every frame, cheap). */
    public static void applyFields(Screen screen, AbstractContainerMenu menu, GuiState state) {
        if (screen == null) {
            return;
        }
        // Book screens rebuild their own arrows/buttons in a fixed order; the generic channel
        // matches captured widgets by children index, so a mismatch would overwrite the recorded
        // arrow `visible`/coords onto the rebuilt button. Page text and index are pushed explicitly
        // by syncBookView instead, so skip child writes here.
        boolean bookScreen = screen instanceof net.minecraft.client.gui.screens.inventory.BookViewScreen
                || screen instanceof net.minecraft.client.gui.screens.inventory.BookEditScreen;
        for (com.flashbackinventoryplus.data.FieldEntry entry : state.fields.values()) {
            if (bookScreen && entry.path().startsWith("child")) {
                continue;
            }
            StateCapture.apply(screen, menu, entry);
        }
    }

    public static void applyData(AbstractContainerMenu menu, GuiState state) {
        for (int i = 0; i < state.data.length; i++) {
            try {
                menu.setData(i, state.data[i]);
            } catch (Throwable ignored) {
                // menu without a data slot i
            }
        }
    }

    // ------------------------------------------------------------------ screens

    private static Screen buildScreen(Class<?> screenType, String className, AbstractContainerMenu menu,
                                      LocalPlayer player, Inventory inv, String title, GuiState state) {
        if (screenType == null) {
            return null;
        }
        Component titleComponent = Component.literal(title == null ? "" : title);
        try {
            if (screenType == InventoryScreen.class) {
                return new InventoryScreen(player);
            }
            if (screenType == CreativeModeInventoryScreen.class) {
                return new CreativeModeInventoryScreen(player, player.level().enabledFeatures(), player.isCreative());
            }
            if (screenType == CraftingScreen.class) {
                return menu instanceof CraftingMenu m ? new CraftingScreen(m, inv, titleComponent) : null;
            }
            if (screenType == ContainerScreen.class) {
                return menu instanceof ChestMenu m ? new ContainerScreen(m, inv, titleComponent) : null;
            }
            if (screenType == FurnaceScreen.class) {
                return menu instanceof FurnaceMenu m ? new FurnaceScreen(m, inv, titleComponent) : null;
            }
            if (screenType == SmokerScreen.class) {
                return menu instanceof SmokerMenu m ? new SmokerScreen(m, inv, titleComponent) : null;
            }
            if (screenType == BlastFurnaceScreen.class) {
                return menu instanceof BlastFurnaceMenu m ? new BlastFurnaceScreen(m, inv, titleComponent) : null;
            }
            if (screenType == BrewingStandScreen.class) {
                return menu instanceof BrewingStandMenu m ? new BrewingStandScreen(m, inv, titleComponent) : null;
            }
            if (screenType == EnchantmentScreen.class) {
                return menu instanceof EnchantmentMenu m ? new EnchantmentScreen(m, inv, titleComponent) : null;
            }
            if (screenType == AnvilScreen.class) {
                return menu instanceof AnvilMenu m ? new AnvilScreen(m, inv, titleComponent) : null;
            }
            if (screenType == BeaconScreen.class) {
                return menu instanceof BeaconMenu m ? new BeaconScreen(m, inv, titleComponent) : null;
            }
            if (screenType == GrindstoneScreen.class) {
                return menu instanceof GrindstoneMenu m ? new GrindstoneScreen(m, inv, titleComponent) : null;
            }
            if (screenType == CartographyTableScreen.class) {
                return menu instanceof CartographyTableMenu m ? new CartographyTableScreen(m, inv, titleComponent) : null;
            }
            if (screenType == LoomScreen.class) {
                return menu instanceof LoomMenu m ? new LoomScreen(m, inv, titleComponent) : null;
            }
            if (screenType == SmithingScreen.class) {
                return menu instanceof SmithingMenu m ? new SmithingScreen(m, inv, titleComponent) : null;
            }
            if (screenType == StonecutterScreen.class) {
                if (menu instanceof StonecutterMenu sc) {
                    applyStonecutterRecipes(sc, state);
                }
                return menu instanceof StonecutterMenu m ? new StonecutterScreen(m, inv, titleComponent) : null;
            }
            if (screenType == DispenserScreen.class) {
                return menu instanceof DispenserMenu m ? new DispenserScreen(m, inv, titleComponent) : null;
            }
            if (screenType == HopperScreen.class) {
                return menu instanceof HopperMenu m ? new HopperScreen(m, inv, titleComponent) : null;
            }
            if (screenType == ShulkerBoxScreen.class) {
                return menu instanceof ShulkerBoxMenu m ? new ShulkerBoxScreen(m, inv, titleComponent) : null;
            }
            if (screenType == CrafterScreen.class) {
                return menu instanceof CrafterMenu m ? new CrafterScreen(m, inv, titleComponent) : null;
            }
            if (screenType == HorseInventoryScreen.class) {
                return menu instanceof HorseInventoryMenu m
                        ? new HorseInventoryScreen(m, inv, resolveHorse(player, state),
                        state.fieldInt("menu.__columns", 0))
                        : null;
            }
            if (screenType == MerchantScreen.class) {
                return menu instanceof net.minecraft.world.inventory.MerchantMenu m
                        ? new MerchantScreen(m, inv, titleComponent) : null;
            }
            if (screenType == ChatScreen.class) {
                return new ChatScreen("");
            }
            if (screenType == net.minecraft.client.gui.screens.inventory.BookViewScreen.class) {
                return buildBookView(state, false);
            }
            if (screenType == LecternScreen.class) {
                // The lectern preview is a read-only book view: reuse BookViewScreen (the same
                // superclass LecternScreen extends) instead of the writable-book editor. The editor
                // carries its own sign / done / cancel / finalize buttons that do not belong to a
                // lectern and overlapped the page arrows. BookViewScreen only draws the page text +
                // arrows; we add the lectern's own done / take-book buttons on top.
                return buildBookView(state, true);
            }
            if (screenType == net.minecraft.client.gui.screens.inventory.BookEditScreen.class) {                // The book's pages/title/current page arrive as ordinary captured fields; the screen
                // only has to exist with a writable book in hand so those fields have somewhere to go.
                // The player argument is what the signing page prints as the author ("by &lt;name&gt;"),
                // so it has to be the *recorded* player, not the replay's "Replay Viewer" stand-in.
                return new net.minecraft.client.gui.screens.inventory.BookEditScreen(
                        recordedPlayer(player, state),
                        new ItemStack(net.minecraft.world.item.Items.WRITABLE_BOOK),
                        net.minecraft.world.InteractionHand.MAIN_HAND);
            }
            if (screenType == net.minecraft.client.gui.screens.inventory.SignEditScreen.class
                    || screenType == net.minecraft.client.gui.screens.inventory.HangingSignEditScreen.class) {
                return buildSignEdit(screenType, state);
            }
            return buildModScreen(className, menu, player, inv, titleComponent);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] screen rebuild failed for {}", className, t);
            return null;
        }
    }

    /** Looks up the recorded horse/donkey/mule/llama in the replay world by its recorded UUID. */
    private static AbstractHorse resolveHorse(LocalPlayer player, GuiState state) {
        try {
            com.flashbackinventoryplus.data.FieldEntry entry = state.field("menu.__horseUuid");
            String uuidStr = entry == null ? "" : entry.value();
            if (uuidStr.isEmpty() || player.level() == null) {
                return null;
            }
            java.util.UUID uuid = java.util.UUID.fromString(uuidStr);
            // Reflective getEntities() would look up the intermediary method name and fail; use the
            // public 4-arg query over a box around the player instead.
            java.util.List<net.minecraft.world.entity.Entity> found = new java.util.ArrayList<>();
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(player.blockPosition()).inflate(64);
            player.level().getEntities(
                    net.minecraft.world.level.entity.EntityTypeTest.forClass(net.minecraft.world.entity.Entity.class),
                    box, e -> e.getUUID().equals(uuid), found);
            if (!found.isEmpty() && found.get(0) instanceof AbstractHorse horse) {
                return horse;
            }
        } catch (Throwable ignored) {
            // an entity that is gone by the time this screen rebuilds still gets a menu without a mount
        }
        return null;
    }

    /** Builds a vanilla BookAccess from the captured page texts, or {@code null} when none were recorded. */
    private static net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess bookAccess(GuiState state) {
        com.flashbackinventoryplus.data.FieldEntry pagesEntry = state.field("screen.__bookPages");
        if (pagesEntry == null || pagesEntry.value().isEmpty()) {
            return null;
        }
        java.util.List<Component> pages = new java.util.ArrayList<>();
        for (String s : pagesEntry.value().split("\u0001", -1)) {
            pages.add(Component.literal(s));
        }
        return new net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess(pages);
    }

    /** Rebuilds a read-only book screen (written book in hand) from the captured page texts. */
    private static Screen buildBookView(GuiState state, boolean lectern) {
        try {
            net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess access = bookAccess(state);
            if (access == null) {
                access = new net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess(java.util.List.of());
            }
            net.minecraft.client.gui.screens.inventory.BookViewScreen screen =
                    new net.minecraft.client.gui.screens.inventory.BookViewScreen(access);
            applyInitialPage(screen, state.fieldInt("screen.__bookPage", 0));
            if (lectern) {
                decorateLecternButtons(screen, state);
            }
            return screen;
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] book view rebuild failed", t);
            return null;
        }
    }

    /**
     * Mirrors {@code LecternScreen.createMenuControls}: two buttons at y=196, left "Done" and
     * right "Take Book". The base {@code BookViewScreen} only adds one Done button at y=200; that
     * stray widget is relabeled and reused as the left button, and the take-book button is appended
     * to match the recorded lectern layout. Buttons are added after the screen's own {@code init} has run; the
     * controller re-runs {@code init} on resize, so this is re-applied per frame from the field
     * restore path below.
     */
    /** Re-applied every frame: a screen resize/init wipes added widgets, so redecorate the lectern. */
    public static void decorateIfLectern(Screen screen, GuiState state) {
        if (screen instanceof net.minecraft.client.gui.screens.inventory.BookViewScreen bvs
                && state.screenClass.equals("net.minecraft.class_3935")) {
            decorateLecternButtons(bvs, state);
        }
    }

    /**
     * Sets the page a freshly constructed {@code BookViewScreen} should open on.
     *
     * <p>{@code setPage} must not be used here: it calls {@code updateButtonVisibility}, and the
     * arrow buttons are only created by {@code init}, which has not run yet. That threw
     * {@code NullPointerException: Cannot assign field "field_22764" because "this.field_17122" is
     * null} for every recorded page above 0 and aborted the whole screen rebuild. The page fields are
     * written directly instead; {@link #syncBookView} pushes the recording's page again each frame
     * once the buttons exist.</p>
     */
    private static void applyInitialPage(net.minecraft.client.gui.screens.inventory.BookViewScreen screen,
                                         int page) {
        if (page <= 0) {
            return;
        }
        boolean applied = false;
        try {
            java.lang.reflect.Field current = com.flashbackinventoryplus.util.Reflect.findField(
                    screen.getClass(), "field_17119");
            if (current == null) {
                current = com.flashbackinventoryplus.util.Reflect.findField(screen.getClass(), "currentPage");
            }
            if (current != null) {
                current.setAccessible(true);
                current.setInt(screen, page);
                applied = true;
            }
            java.lang.reflect.Field cached = com.flashbackinventoryplus.util.Reflect.findField(
                    screen.getClass(), "field_17121");
            if (cached == null) {
                cached = com.flashbackinventoryplus.util.Reflect.findField(screen.getClass(), "cachedPage");
            }
            if (cached != null) {
                cached.setAccessible(true);
                cached.setInt(screen, -1);
            }
        } catch (Throwable ignored) {
            applied = false;
        }
        if (!applied) {
            // Last resort: the field names moved. setPage would NPE, so swallow and let the first
            // synced frame (after init) set the page instead.
            try {
                screen.setPage(page);
            } catch (Throwable ignored) {
                // first frame will fix the page
            }
        }
    }

    /**
     * Re-syncs the rebuilt read-only book to the current recorded frame. The screen is built once
     * and reused, so the recorded page index only reaches {@code currentPage} if pushed every
     * frame; {@code setPage} also resets the cached page so the text and page indicator refresh.
     * The BookAccess itself is rebuilt from the recorded page texts in case they changed.
     */
    public static void syncBookView(Screen screen, GuiState state) {
        if (!(screen instanceof net.minecraft.client.gui.screens.inventory.BookViewScreen bvs)) {
            return;
        }
        try {
            int recordedPage = state.fieldInt("screen.__bookPage", 0);
            net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess access = bookAccess(state);
            if (access != null) {
                bvs.setBookAccess(access);
            }
            bvs.setPage(recordedPage);
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] book sync: pages={} recordedPage={} currentPage={}",
                    access == null ? 0 : access.getPageCount(), recordedPage, currentPageOf(bvs));
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.debug("[FlashbackInventory+] book view sync skipped", t);
        }
    }

    private static int currentPageOf(net.minecraft.client.gui.screens.inventory.BookViewScreen bvs) {
        // Match by intermediary name first, then Mojang name; fall back to "first non-static int
        // that is not the cached-page field". The runtime MC jar can expose either mapping.
        try {
            for (String name : new String[]{"field_17119", "currentPage"}) {
                java.lang.reflect.Field f = com.flashbackinventoryplus.util.Reflect.findField(bvs.getClass(), name);
                if (f != null) {
                    f.setAccessible(true);
                    return f.getInt(bvs);
                }
            }
        } catch (Throwable ignored) {
            // fall through to type scan
        }
        try {
            for (Class<?> c = bvs.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() != int.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    String n = f.getName();
                    if (n.equals("field_17121") || n.equals("cachedPage")) {
                        continue;
                    }
                    f.setAccessible(true);
                    return f.getInt(bvs);
                }
            }
        } catch (Throwable ignored) {
            return -1;
        }
        return -1;
    }

    private static void decorateLecternButtons(net.minecraft.client.gui.screens.inventory.BookViewScreen screen,
                                             GuiState state) {
        try {
            int width = state.guiWidth > 0 ? state.guiWidth : screen.width;
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] decorate lectern: children={} width={}",
                    screen.children().size(), width);
            // Per-frame decoration must not pile up: drop any button a previous frame added or
            // relabelled, keeping only the vanilla PageButtons (arrows). The base BookViewScreen's
            // single done button is then relabelled/moved to the left, and one take-book button goes
            // on the right.
            for (Object child : new java.util.ArrayList<>(screen.children())) {
                if (child instanceof net.minecraft.client.gui.screens.inventory.PageButton) {
                    continue;
                }
                if (child instanceof net.minecraft.client.gui.components.Button) {
                    ((com.flashbackinventoryplus.mixin.ScreenAccessor) screen)
                            .flashbackinventoryplus$removeWidget(
                                    (net.minecraft.client.gui.components.events.GuiEventListener) child);
                }
            }
            net.minecraft.client.gui.components.Button.OnPress noop = b -> { };
            int leftX = width / 2 - 100;
            int rightX = width / 2 + 2;
            net.minecraft.client.gui.components.Button done = net.minecraft.client.gui.components.Button.builder(
                    Component.translatable("gui.done"), noop).bounds(leftX, 196, 98, 20).build();
            net.minecraft.client.gui.components.Button takeBook = net.minecraft.client.gui.components.Button.builder(
                    Component.translatable("lectern.take_book"), noop).bounds(rightX, 196, 98, 20).build();
            ((com.flashbackinventoryplus.mixin.ScreenAccessor) screen)
                    .flashbackinventoryplus$addRenderableWidget(done);
            ((com.flashbackinventoryplus.mixin.ScreenAccessor) screen)
                    .flashbackinventoryplus$addRenderableWidget(takeBook);
            FlashbackInventoryPlus.LOGGER.info(
                    "[FlashbackInventory+] decorate lectern: done, children={}", screen.children().size());
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] lectern button decorate failed", t);
        }
    }

    /**
     * The entity the GUI timeline belongs to - i.e. the player who was recorded. Used wherever a
     * rebuilt screen prints the player's own name: {@code BookEditScreen} bakes
     * {@code "by <name>"} into {@code ownerText} in its constructor, so passing the viewer gives
     * "by Replay Viewer" instead of the recorded player's name.
     */
    private static Player recordedPlayer(Player viewer, GuiState state) {
        try {
            net.minecraft.client.Minecraft minecraft = net.minecraft.client.Minecraft.getInstance();
            if (minecraft.level == null) {
                return viewer;
            }
            java.util.UUID recorded = ReplayGuiStore.resolvedGuiUuid(viewer.getUUID(), minecraft.level.dimension());
            if (recorded == null) {
                return viewer;
            }
            for (Player candidate : minecraft.level.players()) {
                if (candidate.getUUID().equals(recorded)) {
                    return candidate;
                }
            }
        } catch (Throwable ignored) {
            // a replay without that entity still gets the viewer
        }
        return viewer;
    }

    /**
     * Rebuilds a sign (or hanging sign) editing screen.
     *
     * <p>Neither of these has a menu: the screen is bound to a {@code SignBlockEntity}. We fabricate
     * one with the recorded wood type so the background model matches, pick the recorded face
     * (front/back), and let the generic field restore push the four text lines into the screen's
     * final {@code messages} array.</p>
     */
    private static Screen buildSignEdit(Class<?> screenType, GuiState state) {
        // Captured under fixed synthetic keys, because a field lookup by Mojang name (`woodType`
        // / `isFrontText`) never resolves at runtime - fields are intermediary-named there. Older
        // replays recorded before this existed simply fall back to oak / front face.
        com.flashbackinventoryplus.data.FieldEntry wood = state.field("screen.__woodType");
        if (wood == null) {
            wood = state.field("screen.woodType");
        }
        String woodName = wood == null ? null : wood.value();
        boolean hanging = screenType == net.minecraft.client.gui.screens.inventory.HangingSignEditScreen.class;
        net.minecraft.world.level.block.Block block = signBlockFor(woodName, hanging);
        net.minecraft.world.level.block.state.BlockState blockState = block.defaultBlockState();
        boolean front = state.fieldBool("screen.__isFrontText", state.fieldBool("screen.isFrontText", true));
        if (hanging) {
            return new net.minecraft.client.gui.screens.inventory.HangingSignEditScreen(
                    new net.minecraft.world.level.block.entity.HangingSignBlockEntity(
                            net.minecraft.core.BlockPos.ZERO, blockState), front, false);
        }
        return new net.minecraft.client.gui.screens.inventory.SignEditScreen(
                new net.minecraft.world.level.block.entity.SignBlockEntity(
                        net.minecraft.core.BlockPos.ZERO, blockState), front, false);
    }

    /** Finds a sign block of the recorded wood type; falls back to oak so the screen always builds. */
    private static net.minecraft.world.level.block.Block signBlockFor(String woodName, boolean hanging) {
        net.minecraft.world.level.block.Block fallback = hanging
                ? net.minecraft.world.level.block.Blocks.OAK_HANGING_SIGN
                : net.minecraft.world.level.block.Blocks.OAK_SIGN;
        try {
            if (woodName == null || woodName.isBlank()) {
                return fallback;
            }
            net.minecraft.world.level.block.state.properties.WoodType wood =
                    net.minecraft.world.level.block.state.properties.WoodType.values()
                            .filter(w -> w.name().equals(woodName))
                            .findFirst()
                            .orElse(null);
            if (wood == null) {
                return fallback;
            }
            for (net.minecraft.world.level.block.Block candidate
                    : net.minecraft.core.registries.BuiltInRegistries.BLOCK) {
                if (!(candidate instanceof net.minecraft.world.level.block.SignBlock signBlock)
                        || !signBlock.type().equals(wood)) {
                    continue;
                }
                if (hanging && candidate instanceof net.minecraft.world.level.block.CeilingHangingSignBlock) {
                    return candidate;
                }
                if (!hanging && candidate instanceof net.minecraft.world.level.block.StandingSignBlock) {
                    return candidate;
                }
            }
            return fallback;
        } catch (Throwable t) {
            return fallback;
        }
    }

    /**
     * Fixes the recipe book of a freshly rebuilt container screen.
     * <p>
     * The book's search box is created inside {@code method_2579} / {@code initVisuals}, which vanilla
     * only runs for "narrow" layouts. A rebuilt screen can inherit "book visible" from the player's
     * recipe book state without ever having created that widget, and then the book's render pass
     * throws {@code NullPointerException} on the first frame - exactly the failure in the 16:08 and
     * 11:28 replay logs. We create the widget ourselves; if the field cannot be written we hide the
     * book instead, so the recorded screen still renders.
     */
    public static void initAuxiliaryComponents(Screen screen, GuiState state) {
        if (screen == null) {
            return;
        }
        try {
            boolean open = state == null || state.fieldBool("screen.__recipeBookOpen", true);
            boolean foundBook = false;
            for (Class<?> type = screen.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    if (!isRecipeBook(field.getType())) {
                        continue;
                    }
                    foundBook = true;
                    field.setAccessible(true);
                    Object book = field.get(screen);
                    if (book == null) {
                        continue;
                    }
                    // The component's real `init(width, height, minecraft, widthTooNarrow, menu)`
                    // binds its menu, client recipe book, inventory-change counter and computes the
                    // panel xOffset. Only calling `initVisuals` left those unset: the panel drew at
                    // the default offset (too far left) and its recipe list stayed empty.
                    initRecipeBook(book, screen, state);
                    if (findWidget(book, "EditBox", "class_342") == null) {
                        createSearchBox(book);
                    }
                    setRecipeBookVisible(book, open);
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] recipe book: {} open={} screen={}",
                            book.getClass().getSimpleName(), open, screen.getClass().getSimpleName());
                }
            }
            if (!foundBook && screen.getClass().getName().contains("Furnace")) {
                FlashbackInventoryPlus.LOGGER.info(
                        "[FlashbackInventory+] recipe book: NO component field on {}",
                        screen.getClass().getSimpleName());
            }
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.debug("[FlashbackInventory+] auxiliary component init skipped", t);
        }
    }

    /**
     * Reflectively invokes {@code RecipeBookComponent.init(int width, int height, Minecraft mc,
     * boolean widthTooNarrow, RecipeBookMenu menu)} so the rebuilt book positions itself and reads
     * the recorded menu's ingredients, then refreshes its visuals. The menu comes from the rebuilt
     * screen's own container menu; the width/height follow the recorded GUI size.
     */
    private static void initRecipeBook(Object book, Screen screen, GuiState state) {
        try {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            int width = state != null && state.guiWidth > 0 ? state.guiWidth : screen.width;
            int height = state != null && state.guiHeight > 0 ? state.guiHeight : screen.height;
            boolean narrow = width < 379;
            Object menu = null;
            if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?> container) {
                menu = container.getMenu();
            }
            // init(IILnet/minecraft/client/Minecraft;ZLnet/minecraft/world/inventory/RecipeBookMenu;)V
            java.lang.reflect.Method init = null;
            for (Class<?> c = book.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    init = c.getDeclaredMethod("method_2597", int.class, int.class,
                            net.minecraft.client.Minecraft.class, boolean.class,
                            net.minecraft.world.inventory.RecipeBookMenu.class);
                    break;
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (init == null) {
                try {
                    init = book.getClass().getDeclaredMethod("init", int.class, int.class,
                            net.minecraft.client.Minecraft.class, boolean.class,
                            net.minecraft.world.inventory.RecipeBookMenu.class);
                } catch (NoSuchMethodException ignored) {
                }
            }
            if (init != null) {
                init.setAccessible(true);
                init.invoke(book, width, height, mc, narrow, menu);
                // Vanilla `init` only calls initVisuals when its own recipe-book data says the
                // panel is visible. In a replay world that data rarely matches the recording, so a
                // recorded-closed panel leaves searchBox/filterButton null and its render pass NPEs
                // on the first frame. Run initVisuals once ourselves to build the widgets, then the
                // recorded visible flag (applied right after) hides the whole panel if it was closed.
                tryInitVisuals(book);
                return;
            }
            // Fallback: the older path that only rebuilt the search box / tab textures.
            tryInitVisuals(book);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.debug("[FlashbackInventory+] recipe book init skipped", t);
        }
    }

    /**
     * Re-applies the recorded recipe-book open state every frame. The component's own
     * {@code init}/layout pass can reset the {@code visible} flag from the replay client's recipe
     * book data (which does not match the recording), so without this the panel shows even when
     * the recorded screen had it closed.
     */
    public static void refreshRecipeBook(Screen screen, GuiState state) {
        if (screen == null || state == null) {
            return;
        }
        boolean open = state.fieldBool("screen.__recipeBookOpen", true);
        for (Class<?> type = screen.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
            for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                if (!isRecipeBook(field.getType())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object book = field.get(screen);
                    if (book != null) {
                        setRecipeBookVisible(book, open);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Writes the recipe book's {@code visible} flag (intermediary {@code field_33679}) by type/name. */
    private static void setRecipeBookVisible(Object book, boolean visible) {
        try {
            for (Class<?> c = book.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                    if (f.getType() != boolean.class || java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    if (f.getName().equals("field_33679")) {
                        f.setAccessible(true);
                        f.setBoolean(book, visible);
                        return;
                    }
                }
            }
        } catch (Throwable ignored) {
            // leave the book's own flag untouched
        }
    }

    private static boolean isRecipeBook(Class<?> type) {
        return net.minecraft.client.gui.screens.recipebook.RecipeBookComponent.class.isAssignableFrom(type);
    }

    private static java.lang.reflect.Field searchBoxField(Object book) {
        for (Class<?> c = book.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String name = field.getType().getName();
                if (name.endsWith("EditBox") || name.equals("net.minecraft.class_342")) {
                    return field;
                }
            }
        }
        return null;
    }

    private static Object findWidget(Object owner, String simpleName, String intermediaryName) {
        for (Class<?> c = owner.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                String name = field.getType().getName();
                if (!name.endsWith(simpleName) && !name.equals("net.minecraft." + intermediaryName)) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    Object value = field.get(owner);
                    if (value != null) {
                        return value;
                    }
                } catch (Throwable ignored) {
                    // keep looking
                }
            }
        }
        return null;
    }

    private static void tryInitVisuals(Object book) {
        // "initVisuals" only exists under Mojang mappings (dev runs); production runs use the
        // intermediary name of the same method, which is stable for the single MC version we target.
        for (String name : new String[]{"initVisuals", "method_2579", "method_2585"}) {
            try {
                for (Class<?> c = book.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                    java.lang.reflect.Method method;
                    try {
                        method = c.getDeclaredMethod(name);
                    } catch (NoSuchMethodException e) {
                        continue;
                    }
                    method.setAccessible(true);
                    method.invoke(book);
                    FlashbackInventoryPlus.LOGGER.info(
                            "[FlashbackInventory+] initVisuals via {} on {}, searchBox={} filterButton={}",
                            name, book.getClass().getSimpleName(),
                            findWidget(book, "EditBox", "class_342") != null,
                            findWidget(book, "StateSwitchingButton", "class_361") != null);
                    return;
                }
            } catch (Throwable t) {
                FlashbackInventoryPlus.LOGGER.warn(
                        "[FlashbackInventory+] initVisuals {} failed on {}", name,
                        book.getClass().getSimpleName(), t);
            }
        }
    }

    /** Last resort: put an empty, zero-sized edit box into the book so its render pass cannot NPE. */
    private static void createSearchBox(Object book) {
        try {
            java.lang.reflect.Field field = searchBoxField(book);
            if (field == null) {
                return;
            }
            field.setAccessible(true);
            net.minecraft.client.gui.components.EditBox box = new net.minecraft.client.gui.components.EditBox(
                    net.minecraft.client.Minecraft.getInstance().font, 0, 0, 0, 0, Component.empty());
            field.set(book, box);
        } catch (Throwable ignored) {
            // hidden fallback below
        }
    }

    private static void hideRecipeBook(Object book) {
        for (Class<?> c = book.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field field : c.getDeclaredFields()) {
                if (field.getType() != boolean.class || java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    continue;
                }
                try {
                    field.setAccessible(true);
                    field.setBoolean(book, false);
                } catch (Throwable ignored) {
                    // a field we cannot write is not fatal
                }
            }
        }
    }

    /** Best effort for mod screens: try the constructor shapes most container GUIs use. */
    private static Screen buildModScreen(String className, AbstractContainerMenu menu,
                                         LocalPlayer player, Inventory inv, Component title) {
        Class<?> type = null;
        try {
            type = Class.forName(className);
        } catch (Throwable ignored) {
            return null;
        }
        if (!Screen.class.isAssignableFrom(type)) {
            return null;
        }
        Object[][] candidates = {
                {menu, inv, title},
                {menu, inv},
                {player},
                {}
        };
        for (Object[] args : candidates) {
            try {
                Class<?>[] signature = new Class<?>[args.length];
                for (int i = 0; i < args.length; i++) {
                    signature[i] = args[i] == null ? AbstractContainerMenu.class : args[i].getClass();
                }
                if (menu == null && args.length > 0 && args[0] == menu) {
                    continue;
                }
                java.lang.reflect.Constructor<?> ctor = type.getDeclaredConstructor(signature);
                ctor.setAccessible(true);
                Object screen = ctor.newInstance(args);
                if (screen instanceof Screen s) {
                    return s;
                }
            } catch (Throwable ignored) {
                // try the next shape
            }
        }
        return null;
    }

    /** Resolves the recorded runtime class name; {@code null} when the class is gone. */
    private static Class<?> resolve(String className) {
        if (className == null || className.isEmpty()) {
            return null;
        }
        try {
            return Class.forName(className);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String simpleName(String className) {
        if (className == null || className.isEmpty()) {
            return "";
        }
        int dot = className.lastIndexOf('.');
        return dot < 0 ? className : className.substring(dot + 1);
    }

    /** Mutable ContainerData backed by the recorded integer data slots. */
    static final class SimpleContainerDataHolder implements net.minecraft.world.inventory.ContainerData {
        private final int[] values;

        SimpleContainerDataHolder(int[] values) {
            this.values = values.length == 0 ? new int[4] : values;
        }

        @Override
        public int get(int index) {
            return index >= 0 && index < values.length ? values[index] : 0;
        }

        @Override
        public void set(int index, int value) {
            if (index >= 0 && index < values.length) {
                values[index] = value;
            }
        }

        @Override
        public int getCount() {
            return values.length;
        }
    }
}
