package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import org.junit.jupiter.api.Test;

class LeaseTest {

    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);

    private final AtomicLong nanos = new AtomicLong(Long.MAX_VALUE - 3 * SECOND);
    private final Lease lease = new Lease(nanos::get);

    @Test
    void whoeverComesFirstHoldsIt() {
        take("a");
        assertEquals("a", lease.holder());
        assertEquals("busy", refusal("b").code());
        assertEquals("busy", refusal("a").code());
        assertFalse(refusal("b").getMessage().contains("\"a\""));
    }

    @Test
    void doesNotRunOutWhileItRuns() {
        take("a");
        nanos.addAndGet(200 * SECOND);
        assertEquals("a", lease.holder());
        assertEquals("busy", refusal("b").code());
    }

    @Test
    void staysForItsHolderUntilTheTimeIsUp() {
        take("a");
        lease.ran(5_000);
        nanos.addAndGet(5 * SECOND - 1);
        assertEquals("Another caller holds the controls for up to 1 more seconds.", refusal("b").getMessage());
        take("a");
        lease.ran(5_000);
        nanos.addAndGet(5 * SECOND);
        assertNull(lease.holder());
        take("b");
        lease.ran(0);
        assertNull(lease.holder());
        take("a");
    }

    @Test
    void anEndedHolderNeverGetsItBack() {
        take("a");
        assertTrue(lease.end("a"));
        assertEquals("a", lease.holder());
        lease.ran(60_000);
        assertNull(lease.holder());
        assertEquals("cancelled", refusal("a").code());
        take("b");
        lease.ran(60_000);
        assertFalse(lease.end("b"));
        assertNull(lease.holder());
        assertEquals("cancelled", refusal("b").code());
    }

    @Test
    void aReleaseThatArrivesFirstStillCounts() {
        assertFalse(lease.end("a"));
        assertEquals("cancelled", refusal("a").code());
        take("b");
        assertFalse(lease.end("c"));
        assertEquals("b", lease.holder());
        assertEquals("cancelled", refusal("a").code());
    }

    @Test
    void aStopByThePersonHoldsForEveryoneForAMinute() {
        assertFalse(lease.stop());
        take("a");
        assertTrue(lease.stop());
        lease.ran(60_000);
        assertNull(lease.holder());
        for (String holder : new String[] {"a", "b"}) {
            assertEquals("cancelled", refusal(holder).code());
            assertTrue(refusal(holder).getMessage().contains("for 60 more seconds"), refusal(holder).getMessage());
        }
        nanos.addAndGet(60 * SECOND);
        assertEquals("cancelled", refusal("a").code());
        assertFalse(refusal("a").getMessage().contains("holder"), refusal("a").getMessage());
        take("b");
    }

    @Test
    void aStopCountsUntilFiveSecondsAfterTheRun() {
        take("a");
        lease.ran(0);
        nanos.addAndGet(5 * SECOND - 1);
        assertTrue(lease.stop());
        assertEquals("cancelled", refusal("b").code());
        nanos.addAndGet(60 * SECOND);
        assertFalse(lease.stop());
        assertEquals("cancelled", refusal("a").code());
        take("b");
        lease.end("b");
        lease.ran(0);
        nanos.addAndGet(5 * SECOND);
        assertFalse(lease.stop());
        take("c");
    }

    @Test
    void aReleaseByTheCallerStopsOnlyThatHolder() {
        take("a");
        lease.end("a");
        lease.ran(0);
        assertNull(lease.stopped());
        take("b");
    }

    @Test
    void remembersTheLastSixtyFour() {
        lease.end("first");
        lease.end("again");
        for (int i = 0; i < Lease.REMEMBERED - 2; i++) {
            lease.end("other " + i);
        }
        assertEquals("cancelled", refusal("first").code());
        lease.end("again");
        lease.end("one more");
        take("first");
        lease.ran(0);
        lease.end("and more");
        assertEquals("cancelled", refusal("again").code());
    }

    private void take(String holder) {
        lease.take(holder, nanos.get() + 90 * SECOND);
    }

    private Refusal refusal(String holder) {
        return assertThrows(Refusal.class, () -> take(holder));
    }
}
