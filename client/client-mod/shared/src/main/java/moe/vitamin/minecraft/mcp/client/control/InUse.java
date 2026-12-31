package moe.vitamin.minecraft.mcp.client.control;

import java.time.Duration;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

public final class InUse {

    static final float WATCHED = 0.45f;
    static final float FAINTEST = 0.7f;

    private static final long LASTS = Duration.ofSeconds(20).toNanos();
    private static final long PULSE = Duration.ofSeconds(2).toNanos();

    private final LongSupplier nanos;

    private int running;
    private Long last;

    public InUse(LongSupplier nanos) {
        this.nanos = nanos;
    }

    public <T> T during(Supplier<T> look) {
        synchronized (this) {
            running++;
        }
        try {
            return look.get();
        } finally {
            synchronized (this) {
                running--;
                last = nanos.getAsLong();
            }
        }
    }

    public synchronized void stopped() {
        last = null;
    }

    public synchronized float glow(boolean controlled, boolean recorded, boolean allowed) {
        long now = nanos.getAsLong();
        if (recorded) {
            last = now;
        }
        if (controlled) {
            last = now;
            double turn = 2 * Math.PI * Math.floorMod(now, PULSE) / PULSE;
            return (float) (1 - (1 - FAINTEST) * (1 - Math.cos(turn)) / 2);
        }
        return allowed && (running > 0 || last != null && now - last < LASTS) ? WATCHED : 0;
    }
}
