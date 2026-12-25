package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Locale;

public enum ClientPhase {
    TITLE,
    SINGLEPLAYER,
    CONNECTING,
    CONFIGURATION,
    PLAY,
    DISCONNECTED;

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }
}
