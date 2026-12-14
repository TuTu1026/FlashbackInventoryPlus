package com.flashbackinventoryplus.replay;

import com.flashbackinventoryplus.FlashbackInventoryPlus;
import com.flashbackinventoryplus.data.FieldEntry;
import com.flashbackinventoryplus.store.GuiState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Opens a mod's own container screen at replay time, without a per-mod adapter.
 *
 * <p>Vanilla menus are rebuilt by {@link ReplayScreenFactory} with hand-written code, because each of
 * them needs its own constructor arguments. Mods are open-ended, so this class takes the opposite
 * approach: it reads the class names recorded while the screen was open ({@code screenClass},
 * {@code menuClass}, {@code menu.__slotContainerClass}) and then finds <em>any</em> constructor it can
 * satisfy, filling argument slots purely by parameter <b>type</b>.</p>
 *
 * <p>That is enough for the goal stated in the plan: the screen does not have to be pixel-identical,
 * it has to open, hold the recorded contents, progress values and text, and accept input so the
 * replay can show what the player was doing. Everything a mod screen derives from its own fields is
 * restored afterwards by {@code StateCapture.apply}, which writes the recorded scalars back.</p>
 *
 * <p>Every attempt is logged once per class, so a failing mod can be diagnosed from the log instead
 * of guessed at.</p>
 */
public final class ModScreenCompat {

    /** Smallest argument bundle a constructor can be filled from. */
    public record Context(LocalPlayer player, Inventory inventory, SimpleContainer container,
                          int containerSize, ContainerData data, GuiState state, String title,
                          AbstractContainerMenu menu) {

        Context withMenu(AbstractContainerMenu newMenu) {
            return new Context(player, inventory, container, containerSize, data, state, title, newMenu);
        }
    }

    /** Marker for "this parameter cannot be produced" - the constructor is then skipped. */
    private static final Object UNFILLABLE = new Object();

    private ModScreenCompat() {
    }

    // ------------------------------------------------------------------ menu

    /**
     * Instantiates the recorded menu class. Candidates are tried from the fewest parameters upwards
     * (a simple {@code (int, Inventory)} beats a fiftheen-argument one), and the first one that
     * produces a menu whose slot count matches the recording wins.
     */
    public static AbstractContainerMenu buildMenu(String menuClassName, Context context) {
        Class<?> type = resolve(menuClassName);
        if (type == null || !AbstractContainerMenu.class.isAssignableFrom(type)
                || Modifier.isAbstract(type.getModifiers())) {
            return null;
        }
        List<Constructor<?>> candidates = new ArrayList<>(List.of(type.getDeclaredConstructors()));
        candidates.sort(Comparator.comparingInt(Constructor::getParameterCount));
        AbstractContainerMenu best = null;
        int bestDelta = Integer.MAX_VALUE;
        for (Constructor<?> constructor : candidates) {
            Object instance = instantiate(constructor, context);
            if (!(instance instanceof AbstractContainerMenu menu)) {
                continue;
            }
            if (menu.slots.isEmpty()) {
                continue;
            }
            int delta = Math.abs(menu.slots.size() - context.state().slots.size());
            if (delta == 0) {
                logOnce("menu", menuClassName, "ok via " + signature(constructor));
                return menu;
            }
            if (delta < bestDelta) {
                bestDelta = delta;
                best = menu;
            }
        }
        if (best != null) {
            logOnce("menu", menuClassName, "approximate via slots=" + best.slots.size()
                    + " recorded=" + context.state().slots.size());
        } else {
            logOnce("menu", menuClassName, "no constructor could be satisfied");
        }
        return best;
    }

    // ------------------------------------------------------------------ screen

    /**
     * Instantiates the recorded screen class. The menu built above is offered to any parameter of a
     * menu type, which is what lets a mod screen cast its argument without exploding.
     */
    public static Screen buildScreen(String screenClassName, Context context) {
        Class<?> type = resolve(screenClassName);
        if (type == null || !Screen.class.isAssignableFrom(type) || Modifier.isAbstract(type.getModifiers())) {
            return null;
        }
        List<Constructor<?>> candidates = new ArrayList<>(List.of(type.getDeclaredConstructors()));
        candidates.sort(Comparator.comparingInt(Constructor::getParameterCount));
        for (Constructor<?> constructor : candidates) {
            Object instance = instantiate(constructor, context);
            if (instance instanceof Screen screen) {
                logOnce("screen", screenClassName, "ok via " + signature(constructor));
                return screen;
            }
        }
        logOnce("screen", screenClassName, "no constructor could be satisfied");
        return null;
    }

    // ------------------------------------------------------------------ plumbing

    private static Object instantiate(Constructor<?> constructor, Context context) {
        Class<?>[] parameters = constructor.getParameterTypes();
        Object[] arguments = new Object[parameters.length];
        for (int i = 0; i < parameters.length; i++) {
            Object value = fill(parameters[i], context);
            if (value == UNFILLABLE) {
                return null;
            }
            arguments[i] = value;
        }
        try {
            constructor.setAccessible(true);
            return constructor.newInstance(arguments);
        } catch (Throwable t) {
            // A mod screen that validates its arguments harder than we can guess simply loses this
            // candidate; the next constructor gets a chance.
            return null;
        }
    }

    /**
     * Type-directed argument source. Reference types we do not recognise become {@code null}: most
     * constructors tolerate that, and a constructor that does not will throw, which only costs this
     * one candidate.
     */
    private static Object fill(Class<?> param, Context context) {
        if (param == int.class || param == short.class || param == byte.class || param == long.class) {
            return param == long.class ? 0L : 0;
        }
        if (param == float.class || param == double.class) {
            return param == float.class ? 0f : 0d;
        }
        if (param == boolean.class) {
            return false;
        }
        if (param == char.class) {
            return (char) 0;
        }
        if (Inventory.class.isAssignableFrom(param)) {
            return context.inventory();
        }
        if (AbstractContainerMenu.class.isAssignableFrom(param)) {
            return context.menu() == null ? UNFILLABLE : context.menu();
        }
        if (Player.class.isAssignableFrom(param) || param == net.minecraft.world.entity.LivingEntity.class) {
            return context.player();
        }
        if (ContainerData.class.isAssignableFrom(param)) {
            return context.data();
        }
        if (param == ContainerLevelAccess.class) {
            return ContainerLevelAccess.NULL;
        }
        if (Component.class.isAssignableFrom(param)) {
            return Component.literal(context.title() == null ? "" : context.title());
        }
        if (param == MenuType.class) {
            return null;
        }
        if (ItemStack.class.isAssignableFrom(param)) {
            return ItemStack.EMPTY;
        }
        if (Level.class.isAssignableFrom(param)) {
            return context.player() == null ? UNFILLABLE : context.player().level();
        }
        if (Container.class.isAssignableFrom(param)) {
            Container recorded = recordedContainer(param, context);
            return recorded == null ? context.container() : recorded;
        }
        if (param.isEnum()) {
            Object[] constants = param.getEnumConstants();
            return constants.length == 0 ? null : constants[0];
        }
        if (param == net.minecraft.network.FriendlyByteBuf.class
                || param.getName().endsWith("FriendlyByteBuf")) {
            // No packet exists in a replay; a screen that truly needs one cannot be rebuilt.
            return UNFILLABLE;
        }
        return null;
    }

    /**
     * Some mod menus take their own container subclass. When the recording told us which class that
     * was, try to instantiate it (with a size, or empty) so the cast inside the mod succeeds.
     */
    private static Container recordedContainer(Class<?> param, Context context) {
        String name = null;
        GuiState state = context.state();
        if (state != null) {
            FieldEntry entry = state.field("menu.__slotContainerClass");
            if (entry != null) {
                name = entry.value();
            }
        }
        if (name == null || name.isEmpty()) {
            return null;
        }
        Class<?> type = resolve(name);
        if (type == null || !param.isAssignableFrom(type)) {
            return null;
        }
        int size = Math.max(1, context.containerSize());
        try {
            Constructor<?> withSize = type.getDeclaredConstructor(int.class);
            withSize.setAccessible(true);
            Object instance = withSize.newInstance(size);
            return instance instanceof Container container ? container : null;
        } catch (Throwable ignored) {
            // fall through to the no-arg shape
        }
        try {
            Constructor<?> empty = type.getDeclaredConstructor();
            empty.setAccessible(true);
            Object instance = empty.newInstance();
            return instance instanceof Container container ? container : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> resolve(String className) {
        if (className == null || className.isEmpty()) {
            return null;
        }
        try {
            return Class.forName(className, false, ModScreenCompat.class.getClassLoader());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String signature(Constructor<?> constructor) {
        StringBuilder builder = new StringBuilder("(");
        Class<?>[] parameters = constructor.getParameterTypes();
        for (int i = 0; i < parameters.length; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(parameters[i].getSimpleName());
        }
        return builder.append(')').toString();
    }

    private static final java.util.Set<String> LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void logOnce(String phase, String className, String message) {
        if (!LOGGED.add(phase + "|" + className + "|" + message)) {
            return;
        }
        FlashbackInventoryPlus.LOGGER.info("[FlashbackInventory+] mod {} {}: {}",
                phase, simpleName(className), message);
    }

    private static String simpleName(String className) {
        if (className == null) {
            return "?";
        }
        int dot = className.lastIndexOf('.');
        return dot < 0 ? className : className.substring(dot + 1);
    }

    /** Exposed for diagnostics: does the replay client know this screen class at all? */
    public static boolean knows(String className) {
        return resolve(className) != null;
    }
}