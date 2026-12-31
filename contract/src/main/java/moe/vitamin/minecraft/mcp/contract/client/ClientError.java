package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum ClientError {
    BAD_REQUEST(400),
    UNAUTHORIZED(401),
    ORIGIN_NOT_ALLOWED(403),
    HOST_NOT_ALLOWED(403),
    SERVER_NOT_ALLOWED(403),
    CONTROL_DISABLED(403),
    COMMAND_NOT_LISTED(403),
    NOT_FOUND(404),
    NOT_RENDERING(409),
    TIMEOUT(409),
    IMAGE_TOO_LARGE(409),
    BUSY(409),
    TARGET_MISMATCH(409),
    INPUT_IGNORED(409),
    CANCELLED(409),
    NOT_PAIRED(409),
    NOT_RESTARTED(409),
    NOT_RECORDING(409),
    TOO_LARGE(413),
    INTERNAL(500);

    private final int status;

    ClientError(int status) {
        this.status = status;
    }

    public int status() {
        return status;
    }

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<ClientError> of(String wire) {
        return Arrays.stream(values()).filter(error -> error.wire().equals(wire)).findFirst();
    }
}
