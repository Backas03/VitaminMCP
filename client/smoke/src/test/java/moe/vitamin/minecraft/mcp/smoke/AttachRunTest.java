package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AttachRunTest {

    @TempDir
    Path out;

    private final Spec spec = Screens.spec();
    private final FakeTransport transport = new FakeTransport();
    private final List<String> shown = new java.util.ArrayList<>(List.of("none"));
    private String pairedBy = "uuid";
    private int longestSide = 1280;
    private boolean synced = true;
    private int listedFrom = 1;
    private boolean explained;
    private int silentFrom = Integer.MAX_VALUE;
    private String reason = " did not answer within 1000 ms";
    private int starts;
    private Duration listedWithin = Duration.ofSeconds(30);
    private final Map<String, Object> report = new LinkedHashMap<>();
    private boolean dispatches = true;
    private boolean stale;
    private FakeMcp mcp;

    private Judge.Verdict attach() throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.titleScreen());
                RunningClient running = client.running()) {
            mcp = new FakeMcp(out.resolve("home/shots"), session -> new FakeMcp.Seen(
                    client.instanceId, pairedBy, "play", Screens.normal(stale ? "a" : shown.getLast())));
            mcp.longestSide = longestSide;
            mcp.synced = synced;
            mcp.clients = session -> ++starts >= listedFrom
                    ? List.of(Map.of("instanceId", client.instanceId))
                    : List.of();
            mcp.clientsNote = session -> explained && starts < listedFrom && starts < silentFrom
                    ? "Not listed: " + client.instanceId + reason + ". A client that did not answer may belong "
                            + "to a game that is still starting up: call client_inspect, or session_start again."
                    : null;
            mcp.command = line -> {
                for (String set : List.of("a", "b")) {
                    if (spec.texts("server", "show", set).contains(line)) {
                        shown.add(set);
                    }
                }
                return dispatches;
            };
            Settings settings = Settings.from(spec, Map.of("mc", "1.21.8", "commands", "stdin",
                    "marker.out", out.toString(), "server.jar", "s.jar", "server.dir", "d",
                    "checks", "attach", "mcp.jar", "m.jar", "agent.jar", "a.jar")::get);
            Camera camera = SmokeMain.attached(spec, settings, mcp, running, report, listedWithin);
            return new SmokeRun(spec, transport, running.control(), camera, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(2)))
                    .run(2);
        }
    }

    @Test
    void judgesTheOriginalFileOfEveryInspectionAfterChangingTheMarkersThroughTheServer() throws IOException {
        Judge.Verdict verdict = attach();
        assertEquals(0, verdict.exitCode(), verdict.messages().toString());
        assertTrue(mcp.commands.containsAll(spec.texts("server", "show", "a")));
        assertTrue(transport.log.stream().noneMatch(line -> line.endsWith("ticks")), transport.log.toString());
    }

    @Test
    void failsWhenTheClientWasNotPairedByUuid() throws IOException {
        pairedBy = "address";
        Judge.Verdict verdict = attach();
        assertEquals(1, verdict.exitCode());
        assertTrue(verdict.messages().toString().contains("pairedBy is address"), verdict.messages().toString());
    }

    @Test
    void failsWhenTheImageBlockWasNotDownscaled() throws IOException {
        longestSide = 1281;
        assertTrue(attach().messages().toString().contains("1281x2"));
    }

    @Test
    void failsWhenTheInspectionWasNotSynced() throws IOException {
        synced = false;
        assertEquals(1, attach().exitCode());
    }

    @Test
    void asksOnceWhenTheClientIsListedFromTheStart() throws IOException {
        assertEquals(0, attach().exitCode());
        assertEquals(1, starts);
        assertEquals(1, report.get("sessionListedAtAttempt"));
    }

    @Test
    void asksAgainUntilTheClientThatDidNotAnswerIsListed() throws IOException {
        listedFrom = 3;
        explained = true;
        assertEquals(0, attach().exitCode());
        assertEquals(3, starts);
        assertEquals(3, report.get("sessionListedAtAttempt"));
        assertTrue(report.get("sessionClientsNote").toString().startsWith("Not listed: "), report.toString());
    }

    @Test
    void failsAtOnceWhenTheClientIsLeftOutWithoutAWord() {
        listedFrom = 2;
        SmokeException failure = assertThrows(SmokeException.class, this::attach);
        assertTrue(failure.getMessage().contains("does not list"), failure.getMessage());
        assertEquals(1, starts);
    }

    @Test
    void failsWhenALaterAnswerLeavesTheClientOutWithoutAWord() {
        listedFrom = 4;
        explained = true;
        silentFrom = 2;
        SmokeException failure = assertThrows(SmokeException.class, this::attach);
        assertTrue(failure.getMessage().contains("does not list"), failure.getMessage());
        assertEquals(2, starts);
    }

    @Test
    void failsAtOnceWhenTheClientIsLeftOutForAnotherReason() {
        listedFrom = 3;
        explained = true;
        reason = ": The client answered HTTP 500";
        SmokeException failure = assertThrows(SmokeException.class, this::attach);
        assertTrue(failure.getMessage().contains("HTTP 500"), failure.getMessage());
        assertEquals(1, starts);
    }

    @Test
    void failsWithTheLastAnswerWhenTheClientIsNeverListed() {
        listedFrom = Integer.MAX_VALUE;
        explained = true;
        listedWithin = Duration.ofMillis(300);
        SmokeException failure = assertThrows(SmokeException.class, this::attach);
        assertTrue(failure.getMessage().contains("does not list")
                && failure.getMessage().contains("\"clientsNote\""), failure.getMessage());
        assertTrue(starts > 1, Integer.toString(starts));
    }

    @Test
    void failsWhenTheAgentRefusesTheCommand() {
        dispatches = false;
        assertTrue(assertThrows(SmokeException.class, this::attach).getMessage().contains("command refused"));
    }

    @Test
    void failsWhenTheFileShowsTheOtherSet() {
        stale = true;
        assertThrows(SmokeException.class, this::attach);
    }
}
