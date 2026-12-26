package moe.vitamin.minecraft.mcp.client.input;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HumanInputTest {

    private static final int ESCAPE = 256;
    private static final int W = 87;
    private static final int RELEASE = 0;
    private static final int PRESS = 1;
    private static final int REPEAT = 2;

    private boolean running;
    private boolean held;
    private int stops;
    private final HumanInput human = new HumanInput(() -> running, () -> {
        stops++;
        boolean stopped = held;
        held = false;
        return stopped;
    });

    @Test
    void leavesThePlayerAloneWhenNobodyHoldsTheControls() {
        assertFalse(human.dropped());
        assertFalse(human.dropsKey(W, PRESS));
        assertFalse(human.dropsKey(ESCAPE, PRESS));
        assertFalse(human.dropsKey(ESCAPE, REPEAT));
        assertFalse(human.dropsKey(ESCAPE, RELEASE));
        assertFalse(human.dropsButton(0, PRESS));
        assertFalse(human.dropsButton(0, RELEASE));
    }

    @Test
    void dropsEverythingWhileItRuns() {
        running = true;
        assertTrue(human.dropped());
        assertTrue(human.dropsKey(W, PRESS));
        assertTrue(human.dropsKey(W, RELEASE));
        assertTrue(human.dropsButton(1, PRESS));
        assertTrue(human.dropsButton(1, RELEASE));
    }

    @Test
    void theWholeEscapeThatStoppedItNeverReachesTheGame() {
        running = true;
        held = true;
        assertTrue(human.dropsKey(ESCAPE, PRESS));
        assertEquals(1, stops);
        running = false;
        assertTrue(human.dropsKey(ESCAPE, REPEAT));
        assertTrue(human.dropsKey(ESCAPE, RELEASE));
        assertEquals(1, stops);
        assertFalse(human.dropsKey(ESCAPE, PRESS));
    }

    @Test
    void escapeAlsoEndsAControlThatOnlyWaits() {
        held = true;
        assertFalse(human.dropsKey(W, PRESS));
        assertTrue(human.dropsKey(ESCAPE, PRESS));
        assertTrue(human.dropsKey(ESCAPE, RELEASE));
        assertFalse(held);
    }

    @Test
    void aButtonHeldAcrossTheEndIsReleasedUnseen() {
        running = true;
        human.holding(0);
        assertTrue(human.dropsButton(1, PRESS));
        running = false;
        assertTrue(human.dropsButton(0, RELEASE));
        assertTrue(human.dropsButton(1, RELEASE));
        assertFalse(human.dropsButton(0, PRESS));
        assertFalse(human.dropsButton(0, RELEASE));
    }
}
