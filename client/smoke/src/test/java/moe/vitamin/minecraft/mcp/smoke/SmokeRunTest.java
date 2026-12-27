package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SmokeRunTest {

    @TempDir
    Path out;

    private final Spec spec = Screens.spec();
    private final FakeTransport transport = new FakeTransport();
    private boolean synced = true;
    private boolean settled = true;

    private Judge.Verdict run(IntFunction<BufferedImage> screen, FakeClient[] seen,
            SmokeRun[] created, int shots) throws IOException {
        try (FakeClient client = new FakeClient(screen);
                ClientControl control = client.control()) {
            seen[0] = client;
            client.synced = synced;
            client.settled = settled;
            created[0] = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(2)));
            return created[0].run(shots);
        }
    }

    @Test
    void alternatesTheSetsOneCaptureEachAfterAWarmUp() throws IOException {
        FakeClient[] client = new FakeClient[1];
        SmokeRun[] run = new SmokeRun[1];
        Judge.Verdict verdict = run(number -> Screens.normal(transport.shown), client, run, 4);
        assertEquals(0, verdict.exitCode(), verdict.messages().toString());
        assertEquals(5, client[0].screenshots);
        assertTrue(Files.exists(out.resolve("extra/warmup-b.png")));
        for (String name : List.of("00-a", "01-b", "02-a", "03-b")) {
            assertTrue(Files.exists(out.resolve(name + ".png")), name);
        }
        assertEquals("fake renderer", run[0].report().get("renderer"));
        assertEquals(List.of(), run[0].report().get("lateMatches"));
        assertEquals(4, ((List<?>) Json.object(run[0].report().get("captureMillis")).get("each")).size());
    }

    @Test
    void waitsTwoServerTicksAfterAChangeAndNoClientFrames() throws IOException {
        run(number -> Screens.normal(transport.shown), new FakeClient[1], new SmokeRun[1], 2);
        List<String> show = spec.texts("server", "show", "a");
        int at = transport.log.indexOf(show.get(0));
        assertEquals(List.of("await " + spec.text("worldMarker", "blocks", "a"), "await 2 ticks"),
                transport.log.subList(at + show.size(), at + show.size() + 2));
    }

    @Test
    void preparesBeforeShowingAndResetsAtTheEnd() throws IOException {
        run(number -> Screens.normal(transport.shown), new FakeClient[1], new SmokeRun[1], 2);
        List<String> setup = spec.texts("server", "setup");
        assertEquals("await player MarkerClient", transport.log.get(0));
        assertEquals(setup, transport.log.subList(1, 1 + setup.size()));
        List<String> reset = spec.texts("server", "reset");
        assertEquals(reset, transport.log.subList(transport.log.size() - reset.size(), transport.log.size()));
    }

    private Judge.Verdict runAfterChurn(boolean terrainStaysUnready) throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.normal(transport.shown));
                ClientControl control = client.control()) {
            transport.onCommand = command -> {
                if (terrainStaysUnready && command.startsWith("fill " + TerrainChurn.WEST + " ")) {
                    client.settled = false;
                }
            };
            SmokeRun run = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5)));
            return run.run(2, new TerrainChurn(transport, control, run.report(), Duration.ofSeconds(5),
                    run::warmUpAgain));
        }
    }

    @Test
    void passesWhenTheCapturesSettleAfterTheTerrainChurn() throws IOException {
        Judge.Verdict verdict = runAfterChurn(false);
        assertEquals(0, verdict.exitCode(), verdict.messages().toString());
        assertTrue(Files.exists(out.resolve("extra/after-churn-b.png")));
    }

    @Test
    void failsWhenTheCapturesNeverSettleAfterTheTerrainChurn() throws IOException {
        Judge.Verdict verdict = runAfterChurn(true);
        assertEquals(1, verdict.exitCode());
        assertTrue(verdict.messages().toString().contains("settled is false"), verdict.messages().toString());
    }

    @Test
    void failsAStaleCaptureEvenWhenALaterOneMatches() throws IOException {
        SmokeRun[] run = new SmokeRun[1];
        Judge.Verdict verdict = run(
                number -> Screens.normal(number == 3 ? "a" : transport.shown),
                new FakeClient[1], run, 2);
        assertEquals(1, verdict.exitCode());
        assertEquals("[{file=01-b.png, laterCaptureMatched=true}]", run[0].report().get("lateMatches").toString());
    }

    @Test
    void failsAMatchingCaptureThatWasNotSynced() throws IOException {
        synced = false;
        Judge.Verdict verdict = run(number -> Screens.normal(transport.shown), new FakeClient[1], new SmokeRun[1], 2);
        assertEquals(1, verdict.exitCode());
        assertTrue(verdict.messages().toString().contains("synced is false"), verdict.messages().toString());
    }

    @Test
    void failsAMatchingCaptureThatNeverSettled() throws IOException {
        settled = false;
        Judge.Verdict verdict = run(number -> Screens.normal(transport.shown), new FakeClient[1], new SmokeRun[1], 2);
        assertEquals(1, verdict.exitCode());
        assertTrue(verdict.messages().toString().contains("settled is false"), verdict.messages().toString());
    }

    @Test
    void failsWhenTheScreenNeverShowsTheMarkers() {
        SmokeException failure = assertThrows(SmokeException.class, () -> run(
                number -> Screens.titleScreen(), new FakeClient[1], new SmokeRun[1], 2));
        assertTrue(failure.getMessage().contains("gui region"), failure.getMessage());
    }

    @Test
    void stopsWaitingForAClientThatAnswersButNeverJoins() throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.titleScreen());
                ClientControl control = client.control()) {
            client.inWorld = false;
            SmokeRun run = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofHours(1), Duration.ofMillis(300), Duration.ofSeconds(2)));
            SmokeException failure = assertThrows(SmokeException.class, () -> run.run(2));
            assertTrue(failure.getMessage().contains("to be in the world"), failure.getMessage());
        }
    }

    private SmokeException neverJoins(Duration within) throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.titleScreen());
                ClientControl control = client.control()) {
            client.inWorld = false;
            client.phase = "disconnected";
            SmokeRun run = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), within, Duration.ofSeconds(2)));
            return assertThrows(SmokeException.class, () -> run.run(2));
        }
    }

    @Test
    void stopsWaitingAtOnceWhenTheServerStalledTheJoin() throws IOException {
        transport.joins.read(ServerLines.stalls("MarkerClient"));
        SmokeException failure = neverJoins(Duration.ofHours(1));
        assertEquals(ServerLines.stalls("MarkerClient"),
                assertInstanceOf(JoinStalled.class, failure).line());
    }

    @Test
    void waitsAsBeforeWhenTheServerLostThePlayerOtherwise() throws IOException {
        transport.joins.read(ServerLines.lost("MarkerClient", "Timed out"));
        transport.joins.read(ServerLines.stalls("Another"));
        transport.joins.read(ServerLines.arrives("MarkerClient"));
        transport.joins.read(ServerLines.stalls("MarkerClient"));
        SmokeException failure = neverJoins(Duration.ofMillis(300));
        assertInstanceOf(Await.TimedOut.class, failure);
        assertTrue(failure.getMessage().contains("to be in the world"), failure.getMessage());
    }

    @Test
    void keepsWaitingWhileTheTitleScreenRefusesTheHarness() throws IOException {
        try (FakeClient client = new FakeClient(number -> Screens.titleScreen());
                ClientControl control = client.control()) {
            client.allowed = false;
            SmokeRun run = new SmokeRun(spec, transport, control, out, () -> true,
                    new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofMillis(300), Duration.ofSeconds(2)));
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
