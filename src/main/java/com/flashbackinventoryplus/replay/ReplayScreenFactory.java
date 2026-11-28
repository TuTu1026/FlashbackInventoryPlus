package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.data.OfferData;
import com.flashbackinventoryplus.data.SlotData;
import com.flashbackinventoryplus.record.StateCapture;
import com.flashbackinventoryplus.store.GuiState;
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
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.LoomMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.inventory.SmithingMenu;
import net.minecraft.world.inventory.SmokerMenu;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.inventory.ShulkerBoxMenu;
import net.minecraft.world.item.ItemStack;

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

        SimpleContainer container = new SimpleContainer(Math.max(1, containerSize));
        for (SlotData slot : state.slots) {
            if (slot.index() < containerSize) {
                container.setItem(slot.index(), slot.stack().copy());
            }
        }
        SimpleContainerDataHolder data = new SimpleContainerDataHolder(state.data);

        AbstractContainerMenu menu = buildMenu(menuType, player, inventory, container, containerSize, data, state);
        if (menu != null) {
            applySlots(menu, state);
            applyData(menu, state);
        }

        Screen screen = buildScreen(screenType, state.screenClass, menu, player, inventory, state.title);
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
        return new Built(screen, menu, "ok");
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
            if (menuType == BeaconMenu.class) {
                return new BeaconMenu(0, container, data, net.minecraft.world.inventory.ContainerLevelAccess.NULL);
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
    }

    /** Re-applies the recorded screen/widget/menu fields (called every frame, cheap). */
    public static void applyFields(Screen screen, AbstractContainerMenu menu, GuiState state) {
        if (screen == null) {
            return;
        }
        for (com.flashbackinventoryplus.data.FieldEntry entry : state.fields.values()) {
            StateCapture.apply(screen, menu, entry);
        }
    }

    private static void applyData(AbstractContainerMenu menu, GuiState state) {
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
                                      LocalPlayer player, Inventory inv, String title) {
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
            if (screenType == MerchantScreen.class) {
                return menu instanceof net.minecraft.world.inventory.MerchantMenu m
                        ? new MerchantScreen(m, inv, titleComponent) : null;
            }
            if (screenType == ChatScreen.class) {
                return new ChatScreen("");
            }
            return buildModScreen(className, menu, player, inv, titleComponent);
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.warn("[FlashbackInventory+] screen rebuild failed for {}", className, t);
            return null;
        }
    }

    /**
     * Fixes the recipe book of a freshly rebuilt container screen.
     * <p>
     * Vanilla builds the book's widgets lazily in {@code initVisuals()}, and only calls that when the
     * player had the book open. A rebuilt screen inherits "book visible" from the player's recipe
     * book state, but its search box was never created, so the book's render pass throws a
     * {@code NullPointerException} on the first frame - which is exactly the failure seen in the
     * 16:08 replay log. We create the visuals; if that is impossible we hide the book instead, so
     * the recorded screen itself still renders.
     */
    public static void initAuxiliaryComponents(Screen screen) {
        if (screen == null) {
            return;
        }
        try {
            for (Class<?> type = screen.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (java.lang.reflect.Field field : type.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    if (!isRecipeBook(field.getType())) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object book = field.get(screen);
                    if (book == null) {
                        continue;
                    }
                    if (findWidget(book, "EditBox", "class_342") != null) {
                        continue;
                    }
                    tryInitVisuals(book);
                    if (findWidget(book, "EditBox", "class_342") == null) {
                        hideRecipeBook(book);
                    }
                }
            }
        } catch (Throwable t) {
            FlashbackInventoryPlus.LOGGER.debug("[FlashbackInventory+] auxiliary component init skipped", t);
        }
    }

    private static boolean isRecipeBook(Class<?> type) {
        String name = type.getName();
        return name.endsWith("RecipeBookComponent") || name.equals("net.minecraft.class_507");
    }

    private static Object findWidget(Object owner, String simpleName, String intermediaryName) {
        for (java.lang.reflect.Field field : owner.getClass().getDeclaredFields()) {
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
        return null;
    }

    private static void tryInitVisuals(Object book) {
        // "initVisuals" only exists under Mojang mappings (dev runs); production runs use the
        // intermediary name of the same method, which is stable for the single MC version we target.
        for (String name : new String[]{"initVisuals", "method_2585"}) {
            try {
                java.lang.reflect.Method method = book.getClass().getDeclaredMethod(name);
                method.setAccessible(true);
                method.invoke(book);
                return;
            } catch (Throwable ignored) {
                // try the next name
            }
        }
    }

    private static void hideRecipeBook(Object book) {
        for (java.lang.reflect.Field field : book.getClass().getDeclaredFields()) {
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

    /** Best effort for mod screens: try the constructor shapes most container GUIs use. */    private static Screen buildModScreen(String className, AbstractContainerMenu menu,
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
