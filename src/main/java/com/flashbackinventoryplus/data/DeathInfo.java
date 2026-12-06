package com.flashbackinventoryplus.data;

import net.minecraft.network.RegistryFriendlyByteBuf;

/** What the recorded player's death looked like: the message the game printed, and hardcore or not. */
public record DeathInfo(String message, boolean hardcore) {

    private static final int MAX_MESSAGE = 1000;

    public DeathInfo {
        message = message == null ? "" : message;
        if (message.length() > MAX_MESSAGE) {
            message = message.substring(0, MAX_MESSAGE);
        }
    }

    public void write(RegistryFriendlyByteBuf buf) {
        buf.writeUtf(message);
        buf.writeBoolean(hardcore);
    }

    public static DeathInfo read(RegistryFriendlyByteBuf buf) {
        return new DeathInfo(buf.readUtf(MAX_MESSAGE), buf.readBoolean());
    }
}
