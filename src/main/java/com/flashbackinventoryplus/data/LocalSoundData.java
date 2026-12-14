package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * One client-local sound, recorded at the exact world position it was played from.
 *
 * <p>Server-broadcast sounds arrive as packets, so the replay restores them on its own. A whole
 * family of sounds never takes that route: the local client plays them itself through
 * {@code ClientLevel.playLocalSound}. Hurt, death, {@code /title} chimes, item pickup and level-up
 * all live there, which is why a replay with a full packet stream can still be silent when the
 * recorded player takes damage.</p>
 *
 * <p>Captured at {@code playLocalSound} and replayed as a positional instance at the recorded
 * coordinates, so distance and direction behave exactly as they did live.</p>
 */
public record LocalSoundData(String location, int source, float volume, float pitch,
                             double x, double y, double z) {

    public static LocalSoundData read(RegistryFriendlyByteBuf buf) {
        return new LocalSoundData(buf.readUtf(), buf.readVarInt(), buf.readFloat(), buf.readFloat(),
                buf.readDouble(), buf.readDouble(), buf.readDouble());
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(location == null ? "" : location);
        buf.writeVarInt(source);
        buf.writeFloat(volume);
        buf.writeFloat(pitch);
        buf.writeDouble(x);
        buf.writeDouble(y);
        buf.writeDouble(z);
    }
}