package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class LaunchCallsTest {

    private final Queue<Mcp.Reply> replies = new ArrayDeque<>();
    private final AtomicLong now = new AtomicLong();
    private Duration perCall = Duration.ofSeconds(1);
    private final List<Map<String, Object>> asked = new ArrayList<>();
    private final List<String> started = new ArrayList<>();
    private final Stall stall = new Stall(started::add);
    private String stalledOnTheServer;
    private static final String STALL = "Internal Exception: io.netty.handler.codec.EncoderException: Pipeline has no "
            + "outbound protocol configured, can't process packet ServerboundKeepAlivePacket@1";

    private final Mcp mcp = new Mcp() {
        @Override
        public List<String> tools() {
            return List.of();
        }

        @Override
        public Mcp.Reply call(String tool, Map<String, Object> arguments) {
            now.addAndGet(perCall.toNanos());
            asked.add(Map.of("tool", tool, "arguments", arguments));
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

    private final LaunchCalls stalling = stalling();

    private LaunchCalls stalling() {
        return new LaunchCalls(mcp, "marker", now::get, stall, () -> {
            String line = stalledOnTheServer;
            stalledOnTheServer = null;
            return line;
        });
    }

    private void leftTheServer(String reason) {
        replies.add(new Mcp.Reply(false, "{\"status\":\"not_on_server\",\"client\":\"abc\"}", List.of()));
        String found = reason == null ? "" : ",\"disconnect\":\"" + reason + "\"";
        replies.add(new Mcp.Reply(false, "{\"phase\":\"disconnected\"" + found + "}", List.of()));
    }

    @Test
    void startsOnceMoreAfterTheStallOfTheGameInConfiguration() {
        leftTheServer(STALL);
        answers("stopped", "starting", "ready");

        assertEquals("ready", stalling.until("ready", Duration.ofMinutes(1)).status());
        assertEquals(List.of(STALL), started);
        assertEquals(Map.of("tool", "client_inspect", "arguments", Map.of("what", "diagnostics", "client", "abc")),
                asked.get(1));
        assertEquals(Map.of("tool", "client_launch", "arguments", Map.of("session", "marker", "stop", true)),
                asked.get(2));
    }

    @Test
    void knowsTheStallByTheNameThatHoldsInEvery121Version() {
        String hidden = STALL.replace("ServerboundKeepAlivePacket", "net.minecraft.class_2827");
        leftTheServer(hidden);
        answers("stopped", "ready");

        assertEquals("ready", stalling.until("ready", Duration.ofMinutes(1)).status());
        assertEquals(List.of(hidden), started);
    }

    @Test
    void anotherPacketInTheSameGapIsNotTheStall() {
        leftTheServer(STALL.replace("ServerboundKeepAlivePacket", "net.minecraft.class_28271"));

        assertThrows(SmokeException.class, () -> stalling.until("ready", Duration.ofMinutes(1)));
        assertEquals(List.of(), started);
    }

    @Test
    void failsAtTheStallASecondTimeAlsoInAnotherSession() {
        leftTheServer(STALL);
        answers("stopped", "ready");
        stalling.until("ready", Duration.ofMinutes(1));
        leftTheServer(STALL);

        SmokeException failed = assertThrows(SmokeException.class,
                () -> stalling().until("ready", Duration.ofMinutes(1)));
        assertTrue(failed.getMessage().contains("ServerboundKeepAlivePacket"), failed.getMessage());
        assertEquals(1, started.size());
    }

    @Test
    void startsOnceMoreAfterTheStallThatOnlyTheServerKnows() {
        stalledOnTheServer = ServerLines.stalls("MarkerClient");
        answers("joining", "not_on_server", "stopped", "ready");

        assertEquals("ready", stalling.until("ready", Duration.ofMinutes(1)).status());
        assertEquals(List.of(ServerLines.stalls("MarkerClient")), started);
    }

    @Test
    void failsAtAStallOfTheGameAfterOneOfTheServer() {
        stalledOnTheServer = ServerLines.stalls("MarkerClient");
        answers("not_on_server", "stopped");
        leftTheServer(STALL);

        assertThrows(SmokeException.class, () -> stalling.until("ready", Duration.ofMinutes(1)));
        assertEquals(List.of(ServerLines.stalls("MarkerClient")), started);
    }

    @Test
    void failsAtAStallOfTheServerAfterOneOfTheGameAndNamesTheLine() {
        leftTheServer(STALL);
        answers("stopped", "ready");
        stalling.until("ready", Duration.ofMinutes(1));
        stalledOnTheServer = ServerLines.stalls("MarkerClient");
        answers("not_on_server");

        SmokeException failed = assertThrows(SmokeException.class,
                () -> stalling.until("ready", Duration.ofMinutes(1)));
        assertTrue(failed.getMessage().contains(ServerLines.stalls("MarkerClient")), failed.getMessage());
        assertEquals(List.of(STALL), started);
    }

    @Test
    void failsAtOnceForAnotherReasonAndSaysIt() {
        leftTheServer("Kicked for flying");

        SmokeException failed = assertThrows(SmokeException.class,
                () -> stalling.until("ready", Duration.ofMinutes(1)));
        assertTrue(failed.getMessage().contains("Kicked for flying"), failed.getMessage());
        assertEquals(List.of(), started);
        assertEquals(2, asked.size());
    }

    @Test
    void failsAtOnceWhenTheProductGivesNoReason() {
        leftTheServer(null);

        SmokeException failed = assertThrows(SmokeException.class,
                () -> stalling.until("ready", Duration.ofMinutes(1)));
        assertTrue(failed.getMessage().contains("no reason"), failed.getMessage());
        assertEquals(2, asked.size());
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
