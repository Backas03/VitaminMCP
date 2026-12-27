package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.util.Locale;

public enum LaunchError {
    PERSON_STOPPED,
    PLAYER_ONLINE,
    BUSY,
    LAUNCHER_NOT_FOUND,
    INSTANCE_NOT_OURS,
    INSTANCE_CHANGED,
    LAUNCH_FAILED,
    GAME_EXITED;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }
}
