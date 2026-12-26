package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;

public record ScreenshotRequest(int timeoutMillis, String annotate) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 10_000;
    public static final int MAX_TIMEOUT_MILLIS = 60_000;
    public static final String ANNOTATE_NONE = "none";
    public static final String ANNOTATE_SLOTS = "slots";

    public ScreenshotRequest {
        Objects.requireNonNull(annotate, "annotate");
        if (timeoutMillis < 1 || timeoutMillis > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(
                    "timeoutMillis must be from 1 to " + MAX_TIMEOUT_MILLIS + " but was: " + timeoutMillis);
        }
    }
}
