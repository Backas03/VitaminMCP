package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import moe.vitamin.minecraft.mcp.smoke.FakeWorld.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiagnoseRunTest {

    @TempDir
    Path out;

    private FakeWorld world;
    private int readOnlyServersStopped;

    @BeforeEach
    void start() throws IOException {
        world = new FakeWorld(out);
    }

    @AfterEach
    void stop() {
        world.stop();
    }

    private Checks diagnose() throws IOException {
        DiagnoseRun run = new DiagnoseRun(Screens.spec(), world, () -> world, out, Path.of("pack.zip"), world.plan,
                new SmokeRun.Timeouts(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ofSeconds(5)),
                FakeWorld.PATIENCE, world.mc);
        try (PackHost host = new PackHost(PackChecks.served(
                BrokenPacks.read(Path.of(System.getProperty("smoke.broken")))))) {
            run.run(new DiagnoseRun.Site("diagnose", world.first, 25565, 25595), host, SmokeMain.unusedPort(),
                    visit -> {
                        visit.accept(new DiagnoseRun.Site(
                                "read-only", world.readOnly, FakeWorld.READ_ONLY_PORT, 25596));
                        readOnlyServersStopped++;
                    });
        }
        return run.checks();
    }

    private void failsOnly(String name, String said) throws IOException {
        Checks checks = diagnose();
        assertEquals(List.of(name), checks.failed(), checks.results().toString());
        assertTrue(checks.results().get(name).toString().contains(said), checks.results().toString());
        assertEquals(1, checks.exitCode());
    }

    @Test
    void passesEveryCheckAgainstAGameThatTellsTheTruth() throws IOException {
        Checks checks = diagnose();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(0, checks.exitCode());
        assertEquals(28, checks.results().size(), checks.results().toString());
        assertEquals(List.of("missingTextureIsReported (a #texture that no model names)"),
                List.copyOf(checks.skipped().keySet()));
        assertEquals(1, world.client.quits);
        assertEquals(1, readOnlyServersStopped);
    }

    @Test
    void startsTheGameOnceMoreWhenTheServerStallsItsJoin() throws IOException {
        world.stallsNextStart = true;
        Checks checks = diagnose();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(2, world.client.quits);
        assertEquals(Map.of("check", "client", "reason", ServerLines.stalls("MarkerClient")),
                checks.notes().get(Stall.NOTE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.21.1", "1.21.3", "1.21.4", "1.21.5", "26.1.2"})
    void passesEveryCheckWithEveryVersion(String mc) throws IOException {
        world.mc = mc;
        Checks checks = diagnose();
        assertEquals(List.of(), checks.failed(), checks.results().toString());
        assertEquals(28, checks.results().size(), checks.results().toString());
    }

    @Test
    void saysThatItemsOfTheOldestVersionNameNoModel() throws IOException {
        world.mc = "1.21.1";
        assertEquals("items name their model from 1.21.2 on",
                diagnose().skipped().get("drawnProblemsEndWithThePackThatHadThem (a missing item model)"));
        world.stop();
        world = new FakeWorld(out.resolve("again"));
        world.mc = "1.21.3";
        assertEquals(1, diagnose().skipped().size());
    }

    @Test
    void failsWhenTheModDoesNotOfferItsNewAnswers() throws IOException {
        world.client.features = List.of("screenshot", "annotate", "state");
        failsOnly("helloListsWhatTheModCanDo", "expected [screenshot, annotate, state, diagnostics, wait]");
    }

    @Test
    void failsWhenTheSessionHasBotsAfterAll() throws IOException {
        world.with(Fault.BOTS_ARE_AVAILABLE);
        Checks checks = diagnose();
        assertEquals(List.of("sessionOpensWithoutABotRunner", "sessionOfTheReadOnlyAgentOpensWithoutABotRunner"),
                checks.failed(), checks.results().toString());
    }

    @Test
    void failsWhenTheReadOnlyAgentIsNotReadOnly() throws IOException {
        world.with(Fault.AGENT_IS_NOT_READ_ONLY);
        failsOnly("sessionOfTheReadOnlyAgentOpensWithoutABotRunner", "the agent says readOnly is false");
    }

    @Test
    void failsWhenTheClientNeverArrivesOnTheReadOnlyServer() throws IOException {
        world.arrives = false;
        Checks checks = diagnose();
        assertTrue(checks.failed().contains("readOnlyAgentRunsAScenarioThatOnlyReads"), checks.results().toString());
        assertEquals(1, readOnlyServersStopped);
    }

    @Test
    void failsWhenTheTicketOfThePackShowsUpInTheLog() throws IOException {
        world.with(Fault.LOG_KEEPS_THE_QUERY);
        Checks checks = diagnose();
        assertTrue(checks.failed().contains("packTicketStaysOutOfEveryAnswer"), checks.results().toString());
        assertTrue(checks.results().get("packTicketStaysOutOfEveryAnswer").toString()
                .contains("client_inspect: "), checks.results().toString());
    }

    @Test
    void failsWhenAnAnswerIsLargerThanTheBudget() throws IOException {
        world.with(Fault.ANSWERS_ARE_HUGE);
        failsOnly("clientAnswersFitTheBudget", "more than 25600");
    }

    @Test
    void failsWhenNoAnswerCameNearTheBudget() throws IOException {
        world.with(Fault.LONG_LORE_NEVER_ARRIVES);
        Checks checks = diagnose();
        assertEquals(List.of("longTooltipsAreShortenedAndSaidToBe", "clientAnswersFitTheBudget"), checks.failed(),
                checks.results().toString());
        assertTrue(checks.results().get("clientAnswersFitTheBudget").toString().contains("nothing came near"),
                checks.results().toString());
    }

    @Test
    void failsWhenTheClientDiesBeforeItJoins() throws IOException {
        world.client.close();
        Checks checks = diagnose();
        assertEquals(List.of("client"), checks.failed(), checks.results().toString());
    }
}
