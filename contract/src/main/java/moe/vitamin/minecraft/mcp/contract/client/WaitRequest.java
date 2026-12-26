package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record WaitRequest(String condition, String title, int timeoutMillis) {

    public static final String SETTLED = "settled";
    public static final String PACK_LOADED = "pack_loaded";
    public static final String SCREEN_OPEN = "screen_open";
    public static final List<String> CONDITIONS = List.of(SETTLED, PACK_LOADED, SCREEN_OPEN);

    public WaitRequest {
        Objects.requireNonNull(condition, "condition");
        if (!CONDITIONS.contains(condition)) {
            throw new IllegalArgumentException("condition must be one of " + CONDITIONS + " but was: " + condition);
        }
        if (title != null && !condition.equals(SCREEN_OPEN)) {
            throw new IllegalArgumentException("title belongs to " + SCREEN_OPEN + " only, not to " + condition + ".");
        }
        if (title != null && title.isBlank()) {
            throw new IllegalArgumentException("title must not be blank. Leave it out to wait for any screen.");
        }
        if (timeoutMillis < 1 || timeoutMillis > ScreenshotRequest.MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException("timeoutMillis must be from 1 to "
                    + ScreenshotRequest.MAX_TIMEOUT_MILLIS + " but was: " + timeoutMillis);
        }
    }
}
