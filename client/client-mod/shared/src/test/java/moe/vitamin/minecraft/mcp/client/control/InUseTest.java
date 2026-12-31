package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class InUseTest {

    private long now = Long.MAX_VALUE - Duration.ofSeconds(1).toNanos();
    private final InUse use = new InUse(() -> now);

    private float glow() {
        return use.glow(false, false, true);
    }

    private void pass(Duration time) {
        now += time.toNanos();
    }

    @Test
    void aLookShowsWhileItLastsAndTwentySecondsAfter() {
        assertEquals(0, glow());
        assertEquals(InUse.WATCHED, use.during(() -> {
            pass(Duration.ofMinutes(5));
            return glow();
        }));
        pass(Duration.ofSeconds(20).minusNanos(1));
        assertEquals(InUse.WATCHED, glow());
        pass(Duration.ofNanos(1));
        assertEquals(0, glow());
    }

    @Test
    void aLookThatFailsEndsToo() {
        assertThrows(IllegalStateException.class, () -> use.during(() -> {
            throw new IllegalStateException("refused");
        }));
        pass(Duration.ofSeconds(20));
        assertEquals(0, glow());
    }

    @Test
    void nothingShowsOnAServerThatIsNotAllowed() {
        assertEquals(0, use.during(() -> use.glow(false, false, false)));
        assertEquals(0, use.glow(false, false, false));
    }

    @Test
    void controlPulsesBrighterThanALook() {
        now = 0;
        float faintest = 1;
        float brightest = 0;
        for (int i = 0; i < 200; i++) {
            pass(Duration.ofMillis(10));
            float glow = use.glow(true, false, false);
            faintest = Math.min(faintest, glow);
            brightest = Math.max(brightest, glow);
        }
        assertEquals(InUse.FAINTEST, faintest, 0.001);
        assertEquals(1, brightest, 0.001);
    }

    @Test
    void aRecordingShowsTheBorderAsLongAsItRuns() {
        assertEquals(InUse.WATCHED, use.glow(false, true, true));
        pass(Duration.ofMinutes(1));
        assertEquals(InUse.WATCHED, use.glow(false, true, true));
        assertEquals(InUse.WATCHED, glow());
        pass(Duration.ofSeconds(20));
        assertEquals(0, glow());
    }

    @Test
    void controlLeavesTheBorderForTwentySecondsUnlessThePersonStoppedIt() {
        use.glow(true, false, true);
        assertEquals(InUse.WATCHED, glow());
        use.stopped();
        assertEquals(0, glow());
    }
}
