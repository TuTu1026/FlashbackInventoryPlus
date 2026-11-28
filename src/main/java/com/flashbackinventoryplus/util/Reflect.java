package com.flashbackinventoryplus.util;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** Small reflection helpers used by the generic GUI state capture/restore. */
public final class Reflect {

    private Reflect() {
    }

    public static Field findField(Class<?> type, String name) {
        Class<?> c = type;
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (f.getName().equals(name)) {
                    return f;
                }
            }
            c = c.getSuperclass();
        }
        return null;
    }

    public static List<Field> instanceFields(Class<?> type) {
        List<Field> out = new ArrayList<>();
        Class<?> c = type;
        while (c != null && c != Object.class) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (f.isSynthetic()) {
                    continue;
                }
                out.add(f);
            }
            c = c.getSuperclass();
        }
        return out;
    }

    public static Object get(Object owner, Field f) {
        try {
            f.setAccessible(true);
            return f.get(owner);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object getByPath(Object owner, String name) {
        Field f = findField(owner.getClass(), name);
        return f == null ? null : get(owner, f);
    }

    public static boolean set(Object owner, Field f, Object value) {
        try {
            f.setAccessible(true);
            f.set(owner, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Sets a field by name on the object's class (or any superclass). */
    public static boolean setByPath(Object owner, String name, Object value) {
        Field f = findField(owner.getClass(), name);
        if (f == null) {
            return false;
        }
        return set(owner, f, value);
    }

    public static Class<?> classForName(String name, ClassLoader fallback) {
        try {
            return Class.forName(name, false, Reflect.class.getClassLoader());
        } catch (Throwable ignored) {
            try {
                return Class.forName(name, false, fallback);
            } catch (Throwable t) {
                return null;
            }
        }
    }
}
