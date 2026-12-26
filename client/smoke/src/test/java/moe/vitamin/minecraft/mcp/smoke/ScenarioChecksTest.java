package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import moe.vitamin.minecraft.mcp.smoke.FakeWorld.Fault;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class ScenarioChecksTest {

    @TempDir
    Path out;

    private FakeWorld world;
    private ScenarioChecks scenarios;

    @BeforeEach
    void start() throws IOException {
        world = new FakeWorld(out);
        scenarios = new ScenarioChecks(world.scene(), "1");
    }

    @AfterEach
    void stop() {
        world.stop();
    }

    private void fails(Fault fault, Executable check, String said) {
        world.with(fault);
        String message = assertThrows(SmokeException.class, check).getMessage();
        assertTrue(message.contains(said), message);
    }

    private ScenarioChecks readOnly() {
        return new ScenarioChecks(world.readOnlyScene(), "1");
    }

    private MenuChecks menu() {
        return new MenuChecks(world.readOnlyScene(), world.plan, "Look 1");
    }

    @Test
    void passesWhenTheEvidenceHasThePictureAndTheLogOfTheStep() {
        assertDoesNotThrow(scenarios::failureKeepsEvidence);
    }

    @Test
    void failsWhenTheEvidenceHasNoPicture() {
        fails(Fault.EVIDENCE_HAS_NO_PICTURE, scenarios::failureKeepsEvidence, "no new picture");
    }

    @Test
    void failsWhenTheEvidenceShowsAnotherMoment() {
        fails(Fault.EVIDENCE_SHOWS_ANOTHER_MOMENT, scenarios::failureKeepsEvidence,
                "does not show what was on screen");
    }

    @Test
    void failsWhenTheEvidenceHasNoClientLog() {
        fails(Fault.EVIDENCE_HAS_NO_LOG, scenarios::failureKeepsEvidence, "no line the game logged during the step");
    }

    @Test
    void failsWhenTheEvidenceHasLinesFromBeforeTheStep() {
        fails(Fault.EVIDENCE_HAS_OLDER_LOG, scenarios::failureKeepsEvidence, "a line from before the step");
    }

    @Test
    void passesWhenTheLogIsReadPageByPage() {
        assertDoesNotThrow(scenarios::logPagesInOrder);
    }

    @Test
    void failsWhenAPageSkipsALine() {
        fails(Fault.LOG_SKIPS_A_LINE_AT_A_PAGE, scenarios::logPagesInOrder, "page by page");
    }

    @Test
    void failsWhenAPageRepeatsALine() {
        fails(Fault.LOG_REPEATS_A_LINE_AT_A_PAGE, scenarios::logPagesInOrder, "page by page");
    }

    @Test
    void failsWhenThePageIsLongerThanAsked() {
        fails(Fault.LOG_IGNORES_THE_LIMIT, scenarios::logPagesInOrder, "expected pages of at most 5 lines, got [12]");
    }

    @Test
    void passesWhenAReadOnlyAgentRunsAScenarioThatOnlyReads() {
        ScenarioChecks looking = readOnly();
        assertDoesNotThrow(() -> looking.readsWithoutWriting(menu()));
    }

    @Test
    void failsWhenAReadOnlyAgentRefusesAScenarioThatOnlyReads() {
        ScenarioChecks looking = readOnly();
        fails(Fault.READ_ONLY_REFUSES_EVERYTHING, () -> looking.readsWithoutWriting(menu()), "bot_run_scenario");
    }

    @Test
    void passesWhenAReadOnlyAgentRunsNothingOfAScenarioThatWrites() {
        ScenarioChecks looking = readOnly();
        assertDoesNotThrow(looking::writesNothing);
        assertDoesNotThrow(looking::runsNothingItDoesNotKnow);
    }

    @Test
    void failsWhenAScenarioThatWritesRunsForReal() {
        assertTrue(assertThrows(SmokeException.class, scenarios::writesNothing).getMessage()
                .contains("was meant to be refused"));
    }

    @Test
    void failsWhenTheStepsBeforeTheConsoleStepRan() {
        ScenarioChecks looking = readOnly();
        fails(Fault.READ_ONLY_RUNS_UP_TO_THE_CONSOLE_STEP, looking::writesNothing,
                "the pictures after a refused scenario");
    }

    @Test
    void failsWhenTheConsoleStepRanAnyway() {
        ScenarioChecks looking = readOnly();
        fails(Fault.READ_ONLY_RUNS_THE_CONSOLE_STEP, looking::writesNothing, "changed the block");
    }

    @Test
    void failsWhenTheRefusalNamesNoStep() {
        ScenarioChecks looking = readOnly();
        fails(Fault.REFUSAL_NAMES_NO_STEP, looking::runsNothingItDoesNotKnow, "does not name the step dance_1");
    }

    @Test
    void passesWhenTheKickReasonIsReported() {
        assertDoesNotThrow(scenarios::kickReason);
    }

    @Test
    void failsWhenTheKickReasonIsMissing() {
        fails(Fault.KICK_HAS_NO_REASON, scenarios::kickReason, "expected goodbye-1");
    }
}
