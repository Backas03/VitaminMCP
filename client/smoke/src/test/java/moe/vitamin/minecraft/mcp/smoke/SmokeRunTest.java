package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeRunTest {

    @TempDir
    Path out;

    private final Spec spec = Screens.spec();
    private final FakeTransport transport = new FakeTransport();

    private final class FakeTransport implements Transport {
        final List<String> log = new ArrayList<>();
        String shown = "none";

        @Override
        public void run(List<String> commands) {
            log.addAll(commands);
            for (String set : List.of("a", "b")) {
                if (commands.equals(spec.texts("server", "show", set))) {
                    shown = set;
                }
            }
        }

        @Override
        public void awaitPlayer(String name) {
            log.add("await player " + name);
        }

        @Override
        public void awaitPlayerAt(String name, double x, double y, double z) {
            log.add("await position");
        }

        @Override
        public void awaitBlock(int x, int y, int z, String block) {
            log.add("await " + block);
        }

        @Override
        public void awaitTicks(int ticks) {
            log.add("await ticks");
        }

        @Override
        public boolean reaches(String condition, Duration within) {
            return true;
        }

        @Override
        public void close() {
        }
    }

    private Judge.Verdict run(Function<String, BufferedImage> screen, FakeClient[] seen,
            SmokeRun[] created, int shots) throws IOException {
        try (FakeClient client = new FakeClient(out, screen);
                ClientControl control = new ClientControl(client.port(), FakeClient.TOKEN)) {
            seen[0] = client;
            created[0] = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(2)));
            return created[0].run(shots);
        }
    }

    @Test
    void alternatesTheSetsOneCaptureEachAfterAWarmUp() throws IOException {
        FakeClient[] client = new FakeClient[1];
        SmokeRun[] run = new SmokeRun[1];
        Judge.Verdict verdict = run(name -> Screens.normal(transport.shown), client, run, 4);
        assertEquals(0, verdict.exitCode(), verdict.messages().toString());
        assertEquals(List.of("warmup-b", "00-a", "01-b", "02-a", "03-b"), client[0].captures);
        assertEquals("fake renderer", run[0].report().get("renderer"));
        assertEquals(List.of(), run[0].report().get("lateMatches"));
    }

    @Test
    void preparesBeforeShowingAndResetsAtTheEnd() throws IOException {
        run(name -> Screens.normal(transport.shown), new FakeClient[1], new SmokeRun[1], 2);
        List<String> setup = spec.texts("server", "setup");
        assertEquals("await player MarkerClient", transport.log.get(0));
        assertEquals(setup, transport.log.subList(1, 1 + setup.size()));
        List<String> reset = spec.texts("server", "reset");
        assertEquals(reset, transport.log.subList(transport.log.size() - reset.size(), transport.log.size()));
    }

    @Test
    void failsAStaleCaptureEvenWhenALaterOneMatches() throws IOException {
        SmokeRun[] run = new SmokeRun[1];
        Judge.Verdict verdict = run(
                name -> Screens.normal(name.equals("01-b") ? "a" : transport.shown),
                new FakeClient[1], run, 2);
        assertEquals(1, verdict.exitCode());
        assertEquals("[{file=01-b.png, laterCaptureMatched=true}]", run[0].report().get("lateMatches").toString());
    }

    @Test
    void failsWhenTheScreenNeverShowsTheMarkers() {
        SmokeException failure = assertThrows(SmokeException.class, () -> run(
                name -> Screens.titleScreen(), new FakeClient[1], new SmokeRun[1], 2));
        assertTrue(failure.getMessage().contains("gui region"), failure.getMessage());
    }

    @Test
    void stopsWaitingForAClientThatAnswersButNeverJoins() throws IOException {
        try (FakeClient client = new FakeClient(out, name -> Screens.titleScreen());
                ClientControl control = new ClientControl(client.port(), FakeClient.TOKEN)) {
            client.inWorld = false;
            SmokeRun run = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofHours(1), Duration.ofMillis(300), Duration.ofSeconds(2)));
            SmokeException failure = assertThrows(SmokeException.class, () -> run.run(2));
            assertTrue(failure.getMessage().contains("to be in the world"), failure.getMessage());
        }
    }

    @Test
    void refusesADirectoryThatAlreadyHoldsCaptures() throws IOException {
        Files.createFile(out.resolve("00-a.png"));
        assertThrows(SmokeException.class, () -> SmokeRun.requireNoCaptures(out));
    }
}
