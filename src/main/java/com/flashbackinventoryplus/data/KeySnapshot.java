package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

import java.util.ArrayList;
import java.util.List;

/** Keys held down in a given tick (bottom-right "what was pressed" overlay). */
public record KeySnapshot(List<String> keys, long visualMillis) {

    public static KeySnapshot read(RegistryFriendlyByteBuf buf) {
        int n = buf.readVarInt();
        List<String> keys = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            keys.add(buf.readUtf());
        }
        return new KeySnapshot(keys, buf.readVarLong());
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeVarInt(keys.size());
        for (String k : keys) {
            buf.writeUtf(k);
        }
        buf.writeVarLong(visualMillis);
    }
}
