package moe.vitamin.minecraft.mcp.smoke;

import java.time.Duration;
import java.util.function.Supplier;

final class Await {

    private static final long POLL_MILLIS = 50;

    private Await() {
    }

    static <T> T until(String what, Duration timeout, Supplier<T> probe) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            T value = probe.get();
            if (value != null) {
                return value;
            }
            if (System.nanoTime() - deadline >= 0) {
                throw new SmokeException("timed out after " + timeout.toSeconds() + "s waiting for " + what);
            }
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SmokeException("interrupted waiting for " + what);
            }
        }
    }
}
