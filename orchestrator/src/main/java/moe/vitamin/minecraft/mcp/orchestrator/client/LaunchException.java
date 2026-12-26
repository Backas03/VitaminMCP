package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.util.Objects;

public final class LaunchException extends Exception {

    private static final long serialVersionUID = 1L;

    private final LaunchError error;

    LaunchException(LaunchError error, String message) {
        this(error, message, null);
    }

    LaunchException(LaunchError error, String message, Throwable cause) {
        super(message, cause);
        this.error = Objects.requireNonNull(error, "error");
    }

    public LaunchError error() {
        return error;
    }
}
