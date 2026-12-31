package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;

public record Recording(
        String id,
        boolean running,
        String ended,
        int width,
        int height,
        int frames,
        int skipped,
        long millis,
        long bytes) {

    public static final int FRAMES_PER_SECOND = 30;
    public static final int MAX_WIDTH = 1920;
    public static final int MAX_HEIGHT = 1080;
    public static final long MAX_BYTES = 700L * 1024 * 1024;
    public static final int KEPT_MINUTES = 10;

    public static final String ENDED_STOPPED = "stopped";
    public static final String ENDED_TIME_LIMIT = "time_limit";
    public static final String ENDED_SIZE_LIMIT = "size_limit";
    public static final String ENDED_LEFT_SERVER = "left_server";
    public static final String ENDED_PERSON = "person_stopped";
    public static final String ENDED_FAILED = "failed";

    public Recording {
        Objects.requireNonNull(id, "id");
        if (running == (ended != null)) {
            throw new IllegalArgumentException("a recording has ended for a reason or is running, but was: running="
                    + running + ", ended=" + ended);
        }
    }
}
