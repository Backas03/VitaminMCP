package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LaunchCallsTest {

    private final Queue<Mcp.Reply> replies = new ArrayDeque<>();
    private final AtomicLong now = new AtomicLong();
    private Duration perCall = Duration.ofSeconds(1);

    private final Mcp mcp = new Mcp() {
        @Override
        public List<String> tools() {
            return List.of();
        }

        @Override
        public Mcp.Reply call(String tool, Map<String, Object> arguments) {
            now.addAndGet(perCall.toNanos());
            return replies.remove();
        }

        @Override
        public void close() {
        }
    };

    private final LaunchCalls calls = new LaunchCalls(mcp, "marker", now::get);

    private void answers(String... statuses) {
        for (String status : statuses) {
            replies.add(new Mcp.Reply(false, "{\"status\":\"" + status + "\"}", List.of()));
        }
    }

    @Test
    void callsUntilTheWantedStatusAndKeepsTheLongestCall() {
        answers("waiting_for_launcher", "starting", "joining", "ready");

        assertEquals("ready", calls.until("ready", Duration.ofMinutes(1)).status());
        assertEquals(1000, calls.longestMillis());
    }

    @Test
    void measuresTheTimeFromTheFirstAnswerOfOneStatusToTheFirstOfAnother() {
        answers("starting", "joining", "joining", "joining", "ready");

        calls.until("ready", Duration.ofMinutes(1));

        assertEquals(3000, calls.millisBetween("joining", "ready").orElseThrow());
        assertTrue(calls.millisBetween("not_on_server", "ready").isEmpty());
    }

    @Test
    void failsACallThatTakesLongerThanTheLimit() {
        perCall = Duration.ofMillis(45_001);
        answers("ready");

        SmokeException failed = assertThrows(SmokeException.class, calls::call);
        assertTrue(failed.getMessage().contains("45 s"), failed.getMessage());
    }

    @Test
    void asksAgainWhenTheGameCouldNotBeConfirmed() {
        answers("joining", "not_confirmed", "ready");
        assertEquals("ready", calls.until("ready", Duration.ofMinutes(1)).status());

        answers("not_confirmed", "not_confirmed", "not_on_server");
        assertEquals("not_on_server", calls.confirmed(Duration.ofMinutes(1)).status());
    }

    @Test
    void failsWhenTheGameIsNeverConfirmed() {
        answers("not_confirmed", "not_confirmed", "not_confirmed", "not_confirmed");

        SmokeException failed = assertThrows(SmokeException.class, () -> calls.confirmed(Duration.ofSeconds(3)));
        assertTrue(failed.getMessage().contains("not_confirmed"), failed.getMessage());
    }

    @Test
    void failsAtAStatusThatIsNotOnTheWayToTheWantedOne() {
        answers("starting", "not_on_server");

        assertThrows(SmokeException.class, () -> calls.until("ready", Duration.ofMinutes(1)));
    }

    @Test
    void failsWhenTheWantedStatusNeverComes() {
        answers("starting", "starting", "starting");

        assertThrows(SmokeException.class, () -> calls.until("ready", Duration.ofSeconds(2)));
    }

    @Test
    void waitsForTheErrorCodeItWasToldToExpect() {
        answers("starting");
        replies.add(new Mcp.Reply(true, "player_online: that player is on the server", List.of()));

        assertTrue(calls.refused("player_online", Duration.ofMinutes(1)).contains("on the server"));
    }

    @Test
    void failsAtAnotherErrorCode() {
        replies.add(new Mcp.Reply(true, "launch_failed: no", List.of()));

        assertThrows(SmokeException.class, () -> calls.refused("player_online", Duration.ofMinutes(1)));
    }
}
