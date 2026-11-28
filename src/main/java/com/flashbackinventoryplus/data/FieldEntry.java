package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * A single captured field of a Screen / menu / widget, encoded as text so it stays mod-agnostic.
 * <p>
 * {@code path} is a dotted, positional path such as {@code screen.recipeBookOpen},
 * {@code child2.EditBox.value} or {@code menu.enchantClue}.
 */
public record FieldEntry(String path, byte type, String value) {

    public static final byte BOOL = 0;
    public static final byte INT = 1;
    public static final byte LONG = 2;
    public static final byte FLOAT = 3;
    public static final byte DOUBLE = 4;
    public static final byte STRING = 5;
    public static final byte ENUM = 6;
    public static final byte INT_ARRAY = 7;
    public static final byte STRING_LIST = 8;

    public static FieldEntry read(RegistryFriendlyByteBuf buf) {
        String path = buf.readUtf();
        byte type = buf.readByte();
        String value = buf.readUtf();
        return new FieldEntry(path, type, value);
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(path);
        buf.writeByte(type);
        buf.writeUtf(value);
    }

    public boolean sameAs(FieldEntry other) {
        return other != null && type == other.type && value.equals(other.value);
    }

    /** Encodes an int[] as "a,b,c" (used for enchantment clues, crafter masks, ...). */
    public static String joinInts(int[] values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(values[i]);
        }
        return sb.toString();
    }

    public static int[] splitInts(String value, int expectedLength) {
        if (value == null || value.isEmpty()) {
            return new int[expectedLength];
        }
        String[] parts = value.split(",");
        int[] out = new int[Math.max(expectedLength, parts.length)];
        for (int i = 0; i < parts.length; i++) {
            try {
                out[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException ignored) {
                out[i] = 0;
            }
        }
        return out;
    }
}
