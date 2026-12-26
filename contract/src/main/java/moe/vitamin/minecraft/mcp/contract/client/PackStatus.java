package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

public enum PackStatus {
    WAITING(false, false),
    ACCEPTED(false, false),
    DOWNLOADED(false, false),
    SUCCESSFULLY_LOADED(true, false),
    DECLINED(true, true),
    FAILED_DOWNLOAD(true, true),
    INVALID_URL(true, true),
    FAILED_RELOAD(true, true),
    DISCARDED(true, true);

    private final boolean finished;
    private final boolean failed;

    PackStatus(boolean finished, boolean failed) {
        this.finished = finished;
        this.failed = failed;
    }

    public boolean finished() {
        return finished;
    }

    public boolean failed() {
        return failed;
    }

    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<PackStatus> of(String wire) {
        return Arrays.stream(values()).filter(status -> status.wire().equals(wire)).findFirst();
    }
}
