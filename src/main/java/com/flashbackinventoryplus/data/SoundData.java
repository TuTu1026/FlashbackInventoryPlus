package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

/**
 * One short UI sound that fired during recording - a button click ("哒") being the common case.
 *
 * <p>The rebuilt screens are never actually clicked while replaying, so vanilla's
 * {@code playDownSound} never fires on its own; recording the sound event at click time and playing
 * it back at the same tick restores the feedback the original screen had.</p>
 */
public record SoundData(String location, float volume, float pitch) {

    public static SoundData read(RegistryFriendlyByteBuf buf) {
        String location = buf.readUtf();
        return new SoundData(location, buf.readFloat(), buf.readFloat());
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(location == null ? "" : location);
        buf.writeFloat(volume);
        buf.writeFloat(pitch);
    }
}
