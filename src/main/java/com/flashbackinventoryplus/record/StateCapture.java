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
        List<?> children = childrenOf(screen);
        if (children != null) {
            for (int i = 0; i < children.size(); i++) {
                Object child = children.get(i);
                if (child == null) {
                    continue;
                }
                captureObject(child, "child" + i + "." + child.getClass().getSimpleName(), out);
            }
        }
        return out;
    }

    public static List<FieldEntry> captureMenu(Object menu) {
        List<FieldEntry> out = new ArrayList<>();
        if (menu != null) {
            captureObject(menu, "menu", out);
        }
        return out;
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
            return new FieldEntry(path, FieldEntry.STRING_LIST, String.join("\u0001", strings));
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
                setField(children.get(index), path.substring(second + 1), entry);
            }
        } catch (Throwable ignored) {
            // a mod screen that no longer has this field must not break the render
        }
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
            } else if (type.isEnum()) {
                value = null;
                for (Object constant : type.getEnumConstants()) {
                    if (((Enum<?>) constant).name().equals(entry.value())) {
                        value = constant;
                        break;
                    }
                }
            } else if (type == List.class) {
                value = new ArrayList<>(List.of(entry.value().split("\u0001")));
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
                        || t == int[].class || t == List.class || t == Collection.class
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