package moe.vitamin.minecraft.mcp.client.control;

import java.time.Duration;
import java.util.function.LongSupplier;

public final class RecentUse {

    private static final long LASTS = Duration.ofSeconds(60).toNanos();

    private final LongSupplier nanos;

    private volatile Long last;

    public RecentUse(LongSupplier nanos) {
        this.nanos = nanos;
    }

    public void used() {
        last = nanos.getAsLong();
    }

    public boolean recent() {
        Long at = last;
        return at != null && nanos.getAsLong() - at < LASTS;
    }
}
