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
    private boolean listed = true;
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
            mcp.clients = session -> listed ? List.of(Map.of("instanceId", client.instanceId)) : List.of();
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
            Camera camera = SmokeMain.attached(spec, settings, mcp, running, new LinkedHashMap<>());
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
    void failsWhenTheSessionDoesNotListTheClient() {
        listed = false;
        assertTrue(assertThrows(SmokeException.class, this::attach).getMessage().contains("does not list"));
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
