package com.flashbackinventoryplus.record;

import com.flashbackinventoryplus.config.PlusConfig;
import com.flashbackinventoryplus.data.FieldEntry;
import com.flashbackinventoryplus.util.Reflect;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generic, mod-agnostic GUI state capture.
 * <p>
 * Instead of hard-coding one handler per menu (which would never cover mods), we walk the object
 * graph of the open Screen: the screen's own scalar fields, every widget in {@code screen.children},
 * and the menu's scalar fields. Only values that can be written back as text are captured, so the
 * restore side can set them by path without knowing the concrete class.
 */
public final class StateCapture {

    private static final Map<Class<?>, List<Field>> SCALAR_CACHE = new ConcurrentHashMap<>();

    /** Synthetic key: the text a widget shows ({@code AbstractWidget#getMessage}). */
    private static final String WIDGET_LABEL = ".__label";
    /** Synthetic key prefix: the sprite set an icon button paints. */
    private static final String WIDGET_SPRITES = ".__sprites.";

    private static final String[] SKIP_NAMES = {
            "minecraft", "font", "children", "renderables", "narratables", "screen", "menu",
            "player", "level", "guiGraphics", "pose", "bufferSource", "sprite", "tooltip"
    };

    private StateCapture() {
    }

    // ------------------------------------------------------------------ capture

    public static List<FieldEntry> captureScreen(Object screen) {
        List<FieldEntry> out = new ArrayList<>();
        captureObject(screen, "screen", out);
        if (screen instanceof net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen) {
            captureSignKind(screen, out);
        }
        List<?> children = childrenOf(screen);
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                Object child = children.get(i);
                if (child == null) {
                    continue;
                }
                String prefix = "child" + i + "." + child.getClass().getSimpleName();
                captureObject(child, prefix, out);
                captureWidgetExtras(child, prefix, out);
            }
        }
        return out;
    }

    /**
     * Records what a widget <em>shows</em> rather than what it stores: its label and, for icon buttons,
     * the sprite it paints.
     *
     * <p>Both live in object-typed fields ({@code Component} message, {@code WidgetSprites}), which the
     * scalar pass deliberately skips - so before this a rebuilt button came back with an empty face:
     * a mod container with "Extract" / "Insert" buttons replayed as blank boxes, and an icon-only
     * button (recipe-book arrows, page arrows) replayed as nothing at all.</p>
     */
    private static void captureWidgetExtras(Object child, String prefix, List<FieldEntry> out) {
        if (!(child instanceof net.minecraft.client.gui.components.AbstractWidget widget)) {
            return;
        }
        if (PlusConfig.get().recordText) {
            try {
                net.minecraft.network.chat.Component message = widget.getMessage();
                String label = message == null ? "" : message.getString();
                if (!label.isBlank()) {
                    out.add(new FieldEntry(prefix + WIDGET_LABEL, FieldEntry.STRING, clamp(label)));
                }
            } catch (Throwable ignored) {
                // an unreadable label just stays empty, same as before this channel existed
            }
        }
        try {
            for (Field f : Reflect.instanceFields(widget.getClass())) {
                Object value = Reflect.get(widget, f);
                if (value instanceof net.minecraft.client.gui.components.WidgetSprites sprites) {
                    out.add(new FieldEntry(prefix + WIDGET_SPRITES + f.getName(), FieldEntry.STRING_LIST,
                            joinSprites(sprites)));
                }
            }
        } catch (Throwable ignored) {
            // icon-less widgets simply keep whatever sprite the rebuilt button was constructed with
        }
    }

    private static String joinSprites(net.minecraft.client.gui.components.WidgetSprites sprites) {
        return sprites.enabled() + "\u0001" + sprites.disabled() + "\u0001"
                + sprites.enabledFocused() + "\u0001" + sprites.disabledFocused();
    }

    public static List<FieldEntry> captureMenu(Object menu) {
        List<FieldEntry> out = new ArrayList<>();
        if (menu != null) {
            captureObject(menu, "menu", out);
            captureSlotContainers(menu, out);
        }
        return out;
    }

    /**
     * Records which class actually backs the menu's own slots, so the replay can hand a mod menu the
     * container type it casts its constructor argument to.
     *
     * <p>The player's own inventory container is skipped on purpose: {@code Inventory} is always
     * available on the replay side, and reporting it would hide a mod container behind it.</p>
     */
    private static void captureSlotContainers(Object menu, List<FieldEntry> out) {
        try {
            if (!(menu instanceof net.minecraft.world.inventory.AbstractContainerMenu containerMenu)) {
                return;
            }
            for (net.minecraft.world.inventory.Slot slot : containerMenu.slots) {
                Object container = slot.container;
                if (container == null) {
                    continue;
                }
                Class<?> type = container.getClass();
                // Vanilla menus are rebuilt by the hand-written dispatch, and the player inventory is
                // always available; only a mod container needs its class name carried over.
                if (!isModContainer(type)) {
                    continue;
                }
                out.add(new FieldEntry("menu.__slotContainerClass", FieldEntry.STRING, type.getName()));
                return;
            }
        } catch (Throwable ignored) {
            // a menu whose slot list is not readable just loses this hint
        }
    }

    private static boolean isModContainer(Class<?> type) {
        return !type.getName().startsWith("net.minecraft.");
    }

    /**
     * Sign editing screens bind to a {@code SignBlockEntity} that is fabricated on replay from the
     * recorded wood type and face, so those two values have to survive the recording. They cannot
     * ride the generic channel: {@code woodType} is an object (never captured) and reading a field
     * by its Mojang name fails in production, where Minecraft classes are intermediary-named
     * ({@code field_xxxx}). So they are captured here under fixed synthetic keys, found by
     * <em>type</em> on the live object.
     */
    private static void captureSignKind(Object screen, List<FieldEntry> out) {
        try {
            String wood = null;
            Boolean front = null;
            for (Class<?> type = screen.getClass();
                 type != null && type != net.minecraft.client.gui.screens.Screen.class;
                 type = type.getSuperclass()) {
                for (Field f : type.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    Object value = Reflect.get(screen, f);
                    if (wood == null && value instanceof net.minecraft.world.level.block.state.properties.WoodType wt) {
                        wood = wt.name();
                    } else if (front == null && value instanceof Boolean b) {
                        front = b;
                    }
                }
            }
            if (wood != null && !wood.isBlank()) {
                out.add(new FieldEntry("screen.__woodType", FieldEntry.STRING, wood));
            }
            if (front != null) {
                out.add(new FieldEntry("screen.__isFrontText", FieldEntry.BOOL, Boolean.toString(front)));
            }
        } catch (Throwable ignored) {
            // a screen we cannot introspect simply gets the oak/front fallback on replay
        }
    }

    private static String clamp(String text) {
        // writeUtf() rejects anything above 32767 chars; a very long book would otherwise throw on
        // a background thread and take the whole recording down.
        return text.length() <= 32000 ? text : text.substring(0, 32000);
    }

    private static void captureObject(Object owner, String prefix, List<FieldEntry> out) {
        for (Field f : scalarFields(owner.getClass())) {
            Object value = Reflect.get(owner, f);
            FieldEntry entry = encode(prefix + "." + f.getName(), value);
            if (entry != null) {
                out.add(entry);
            }
        }
    }

    private static FieldEntry encode(String path, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean b) {
            return new FieldEntry(path, FieldEntry.BOOL, Boolean.toString(b));
        }
        if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
            return new FieldEntry(path, FieldEntry.INT, value.toString());
        }
        if (value instanceof Long) {
            return new FieldEntry(path, FieldEntry.LONG, value.toString());
        }
        if (value instanceof Float) {
            return new FieldEntry(path, FieldEntry.FLOAT, value.toString());
        }
        if (value instanceof Double) {
            return new FieldEntry(path, FieldEntry.DOUBLE, value.toString());
        }
        if (value instanceof String s) {
            if (!PlusConfig.get().recordText) {
                return null;
            }
            return s.length() > 512 ? null : new FieldEntry(path, FieldEntry.STRING, s);
        }
        if (value instanceof Enum<?> e) {
            return new FieldEntry(path, FieldEntry.ENUM, e.name());
        }
        if (value instanceof ResourceLocation rl) {
            return new FieldEntry(path, FieldEntry.STRING, rl.toString());
        }
        if (value instanceof int[] arr) {
            return new FieldEntry(path, FieldEntry.INT_ARRAY, FieldEntry.joinInts(arr));
        }
        if (value instanceof String[] arr) {
            // Sign editing screens keep their four lines in a fixed-length String[]; book screens
            // keep their pages in a List (handled below). Both are plain text, both are replayable.
            if (!PlusConfig.get().recordText) {
                return null;
            }
            return new FieldEntry(path, FieldEntry.STRING_LIST, clamp(String.join("\u0001", arr)));
        }
        if (value instanceof Collection<?> collection) {
            if (!PlusConfig.get().recordText) {
                return null;
            }
            List<String> strings = new ArrayList<>();
            for (Object o : collection) {
                if (!(o instanceof String s)) {
                    return null;
                }
                strings.add(s);
            }
            if (strings.isEmpty()) {
                return null;
            }
            return new FieldEntry(path, FieldEntry.STRING_LIST, clamp(String.join("\u0001", strings)));
        }
        // ItemStack / Component / entity references are deliberately not captured here:
        // stacks come from the slot channel, text from the widget channel.
        return null;
    }

    // ------------------------------------------------------------------ apply

    /** Applies one captured field to the rebuilt screen (best effort, never throws). */
    public static void apply(Object screen, Object menu, FieldEntry entry) {
        try {
            String path = entry.path();
            if (path.startsWith("menu.")) {
                if (menu != null) {
                    setField(menu, path.substring(5), entry);
                }
                return;
            }
            if (path.startsWith("screen.")) {
                setField(screen, path.substring(7), entry);
                return;
            }
            if (path.startsWith("child")) {
                int dot = path.indexOf('.');
                int second = path.indexOf('.', dot + 1);
                if (second < 0) {
                    return;
                }
                int index = Integer.parseInt(path.substring(5, dot));
                List<?> children = childrenOf(screen);
                if (children == null || index < 0 || index >= children.size()) {
                    return;
                }
                Object child = children.get(index);
                String rest = path.substring(second + 1);
                if (applyWidgetExtra(child, rest, entry)) {
                    return;
                }
                setField(child, rest, entry);
            }
        } catch (Throwable ignored) {
            // a mod screen that no longer has this field must not break the render
        }
    }

    /**
     * Restores a widget's label or icon from its synthetic key. Returns {@code false} when the key is
     * not one of ours, so the caller falls through to the ordinary scalar write-back.
     */
    private static boolean applyWidgetExtra(Object child, String rest, FieldEntry entry) {
        if (!(child instanceof net.minecraft.client.gui.components.AbstractWidget widget)) {
            return false;
        }
        if (WIDGET_LABEL.equals(rest)) {
            if (!PlusConfig.get().recordText) {
                return true;
            }
            widget.setMessage(net.minecraft.network.chat.Component.literal(entry.value()));
            return true;
        }
        if (rest.startsWith(WIDGET_SPRITES)) {
            String fieldName = rest.substring(WIDGET_SPRITES.length());
            Field f = Reflect.findField(widget.getClass(), fieldName);
            if (f == null || f.getType() != net.minecraft.client.gui.components.WidgetSprites.class) {
                return true;
            }
            String[] parts = entry.value().split("\u0001", -1);
            if (parts.length < 4) {
                return true;
            }
            net.minecraft.resources.ResourceLocation enabled = net.minecraft.resources.ResourceLocation.tryParse(parts[0]);
            net.minecraft.resources.ResourceLocation disabled = net.minecraft.resources.ResourceLocation.tryParse(parts[1]);
            net.minecraft.resources.ResourceLocation enabledFocused = net.minecraft.resources.ResourceLocation.tryParse(parts[2]);
            net.minecraft.resources.ResourceLocation disabledFocused = net.minecraft.resources.ResourceLocation.tryParse(parts[3]);
            if (enabled == null || disabled == null || enabledFocused == null || disabledFocused == null) {
                return true;
            }
            Reflect.set(widget, f, new net.minecraft.client.gui.components.WidgetSprites(
                    enabled, disabled, enabledFocused, disabledFocused));
            return true;
        }
        return false;
    }

    private static void setField(Object owner, String fieldName, FieldEntry entry) {
        Field f = Reflect.findField(owner.getClass(), fieldName);
        if (f == null) {
            return;
        }
        Class<?> type = f.getType();
        Object value;
        try {
            if (type == boolean.class) {
                value = Boolean.parseBoolean(entry.value());
            } else if (type == int.class || type == byte.class || type == short.class) {
                value = Integer.parseInt(entry.value());
            } else if (type == long.class) {
                value = Long.parseLong(entry.value());
            } else if (type == float.class) {
                value = Float.parseFloat(entry.value());
            } else if (type == double.class) {
                value = Double.parseDouble(entry.value());
            } else if (type == String.class) {
                value = entry.value();
            } else if (type == ResourceLocation.class) {
                value = ResourceLocation.tryParse(entry.value());
            } else if (type == int[].class) {
                int[] current = (int[]) Reflect.get(owner, f);
                int len = current == null ? 0 : current.length;
                value = FieldEntry.splitInts(entry.value(), len);
            } else if (type == String[].class) {
                // The sign's line array is final: write into the existing array instead of replacing it.
                String[] parts = entry.value().split("\u0001", -1);
                String[] current = (String[]) Reflect.get(owner, f);
                if (current != null) {
                    for (int i = 0; i < current.length; i++) {
                        current[i] = i < parts.length ? parts[i] : "";
                    }
                    return;
                }
                value = parts;
            } else if (type == List.class) {
                List<String> parts = new ArrayList<>(List.of(entry.value().split("\u0001", -1)));
                // BookEditScreen's pages list is final too; mutate it when it is mutable.
                Object current = Reflect.get(owner, f);
                if (current instanceof List<?> existing && current instanceof ArrayList) {
                    @SuppressWarnings("unchecked")
                    List<Object> target = (List<Object>) existing;
                    target.clear();
                    target.addAll(parts);
                    return;
                }
                value = parts;
            } else if (type.isEnum()) {
                value = null;
                for (Object constant : type.getEnumConstants()) {
                    if (((Enum<?>) constant).name().equals(entry.value())) {
                        value = constant;
                        break;
                    }
                }
            } else {
                return;
            }
        } catch (Throwable t) {
            return;
        }
        Reflect.set(owner, f, value);
    }

    // ------------------------------------------------------------------ fields

    private static List<Field> scalarFields(Class<?> type) {
        return SCALAR_CACHE.computeIfAbsent(type, c -> {
            List<Field> out = new ArrayList<>();
            for (Field f : Reflect.instanceFields(c)) {
                if (isSkip(f)) {
                    continue;
                }
                Class<?> t = f.getType();
                if (t.isPrimitive() || t == String.class || t.isEnum() || t == ResourceLocation.class
                        || t == int[].class || t == String[].class || t == List.class || t == Collection.class
                        || t == Integer.class || t == Boolean.class || t == Float.class
                        || t == Double.class || t == Long.class) {
                    out.add(f);
                }
            }
            return out;
        });
    }

    private static boolean isSkip(Field f) {
        for (String skip : SKIP_NAMES) {
            if (skip.equals(f.getName())) {
                return true;
            }
        }
        return false;
    }

    private static List<?> childrenOf(Object screen) {
        // Screen#children() is public and remapped like any other call, unlike a field lookup by
        // Mojang name (which fails in production, where Minecraft classes are intermediary-named).
        if (screen instanceof net.minecraft.client.gui.screens.Screen s) {
            try {
                return s.children();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }
}