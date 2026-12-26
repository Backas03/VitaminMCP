package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class WalkerTest {

    private final FakeTransport server = new FakeTransport();
    private final Walker walker = new Walker(server, "Mover", null, Duration.ofMillis(200));

    private static String at(int z) {
        return "Mover has the following entity data: [0.5d, 150.0d, " + z + ".0d]";
    }

    @Test
    void takesAPlayerForStandingAfterTwoStillSamplesInARow() {
        server.position = at(3);
        assertDoesNotThrow(() -> walker.standsStill("the player to stand"));
    }

    @Test
    void doesNotTakeOneStillSampleForStanding() {
        AtomicInteger asked = new AtomicInteger();
        server.whereabouts = () -> at(asked.getAndIncrement() / 2);
        assertThrows(SmokeException.class, () -> walker.standsStill("the player to stand"));
    }
}
