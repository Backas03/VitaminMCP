package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;

public record ScreenshotRequest(int timeoutMillis, String annotate, Integer width, Integer height, Integer guiScale) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 10_000;
    public static final int MAX_TIMEOUT_MILLIS = 60_000;
    public static final String ANNOTATE_NONE = "none";
    public static final String ANNOTATE_SLOTS = "slots";
    public static final int MIN_WIDTH = 320;
    public static final int MIN_HEIGHT = 240;
    public static final int MAX_SIDE = 7680;
    public static final int MAX_PIXELS = 3840 * 2160;
    public static final int MAX_GUI_SCALE = 24;

    public ScreenshotRequest(int timeoutMillis, String annotate) {
        this(timeoutMillis, annotate, null, null, null);
    }

    public ScreenshotRequest {
        Objects.requireNonNull(annotate, "annotate");
        if (timeoutMillis < 1 || timeoutMillis > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(
                    "timeoutMillis must be from 1 to " + MAX_TIMEOUT_MILLIS + " but was: " + timeoutMillis);
        }
        if ((width == null) != (height == null)) {
            throw new IllegalArgumentException("width and height go together: give both or neither");
        }
        if (width != null && (width < MIN_WIDTH || width > MAX_SIDE || height < MIN_HEIGHT || height > MAX_SIDE
                || width * height > MAX_PIXELS)) {
            throw new IllegalArgumentException("the picture must be from " + MIN_WIDTH + "x" + MIN_HEIGHT + " to "
                    + MAX_SIDE + " pixels a side, and have at most as many pixels as 3840x2160, but was: "
                    + width + "x" + height);
        }
        if (guiScale != null && (guiScale < 0 || guiScale > MAX_GUI_SCALE)) {
            throw new IllegalArgumentException(
                    "guiScale must be from 0 to " + MAX_GUI_SCALE + ", where 0 is the game's Auto, but was: " + guiScale);
        }
    }

    public boolean resized() {
        return width != null || guiScale != null;
    }
}
