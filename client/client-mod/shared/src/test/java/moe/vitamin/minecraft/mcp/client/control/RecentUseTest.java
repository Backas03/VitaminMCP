package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class RecentUseTest {

    private long now = -5;

    @Test
    void lastsAMinuteAfterTheLastUse() {
        RecentUse use = new RecentUse(() -> now);
        assertFalse(use.recent());
        use.used();
        now += Duration.ofSeconds(59).toNanos();
        assertTrue(use.recent());
        use.used();
        now += Duration.ofSeconds(59).toNanos();
        assertTrue(use.recent());
        now += Duration.ofSeconds(1).toNanos();
        assertFalse(use.recent());
    }
}
