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
    private boolean unseenLayout;
    private boolean unseenSlots;
    private boolean held;
    private int stops;
    private final HumanInput human = new HumanInput(() -> running, () -> unseenLayout, () -> unseenSlots, () -> {
        stops++;
        boolean stopped = held;
        held = false;
        return stopped;
    });

    @Test
    void leavesThePlayerAloneWhenNobodyHoldsTheControls() {
        assertFalse(human.dropped());
        assertFalse(human.dropsScroll());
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
        assertTrue(human.dropsScroll());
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
    void aClickOnALayoutThePlayerDoesNotSeeIsDroppedWholeAndNothingElseIs() {
        assertFalse(human.dropsButton(1, PRESS));
        unseenLayout = true;
        assertFalse(human.dropsButton(1, RELEASE));
        assertTrue(human.dropsButton(0, PRESS));
        assertTrue(human.dropsScroll());
        assertFalse(human.dropped());
        assertFalse(human.dropsKey(W, PRESS));
        assertFalse(human.dropsKey(W, RELEASE));
        unseenLayout = false;
        assertTrue(human.dropsButton(0, RELEASE));
        assertFalse(human.dropsButton(0, PRESS));
        assertFalse(human.dropsButton(0, RELEASE));
    }

    @Test
    void aKeyThatActsOnASlotThePlayerDoesNotSeeIsDroppedButNotEscapeOrARelease() {
        unseenSlots = true;
        assertTrue(human.dropsKey(W, PRESS));
        assertTrue(human.dropsKey(W, REPEAT));
        assertFalse(human.dropsKey(W, RELEASE));
        assertFalse(human.dropsKey(ESCAPE, PRESS));
        assertFalse(human.dropsKey(ESCAPE, RELEASE));
        assertFalse(human.dropped());
        unseenSlots = false;
        assertFalse(human.dropsKey(W, PRESS));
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
