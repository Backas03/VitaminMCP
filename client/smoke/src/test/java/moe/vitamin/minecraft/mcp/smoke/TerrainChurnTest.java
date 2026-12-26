package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TerrainChurnTest {

    private final List<List<String>> batches = new ArrayList<>();
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final FakeTransport transport = new FakeTransport() {
        @Override
        public void together(List<String> commands) {
            batches.add(commands);
            super.together(commands);
        }

        @Override
        public void awaitTicks(int ticks) {
            onWait.run();
        }
    };
    private FakeClient client;
    private long clock;
    private long everyLookTakes;
    private Runnable onWait = () -> {
    };

    @BeforeEach
    void start() throws IOException {
        client = new FakeClient(number -> Screens.titleScreen());
    }

    @AfterEach
    void stop() {
        client.close();
    }

    private void churn(Duration readyWithin) throws IOException {
        try (ClientControl control = client.control()) {
            new TerrainChurn(transport, control, report, readyWithin, () -> transport.log.add("settle"),
                    () -> clock += everyLookTakes).beforeCaptures();
        }
    }

    private void onChange(int change, Runnable action) {
        AtomicInteger changes = new AtomicInteger();
        transport.onCommand = command -> {
            if (command.startsWith(firstChangedLine()) && changes.incrementAndGet() == change) {
                action.run();
            }
        };
    }

    private void stopBeingReadyFrom(int change) {
        onChange(change, () -> client.terrainReady = false);
    }

    private static boolean clearsTheHeavyBlocks(String command) {
        return command.startsWith("fill " + TerrainChurn.WEST + " " + TerrainChurn.SECTION_FLOORS.getFirst() + " ")
                && command.endsWith(" minecraft:air");
    }

    private void failClearing() {
        Consumer<String> before = transport.onCommand;
        transport.onCommand = command -> {
            if (clearsTheHeavyBlocks(command)) {
                throw new SmokeException("the server is gone");
            }
            before.accept(command);
        };
    }

    private static String firstChangedLine() {
        int y = TerrainChurn.SECTION_FLOORS.getFirst() + 8;
        return "fill " + TerrainChurn.WEST + " " + y + " " + (TerrainChurn.NEAR + 8) + " ";
    }

    private List<List<String>> changes() {
        return batches.subList(1, batches.size() - 2);
    }

    @Test
    void placesTheHeavyBlocksOnceBeforeChangingThem() throws IOException {
        churn(Duration.ofSeconds(5));
        assertEquals(TerrainChurn.SECTION_FLOORS.size(), batches.getFirst().size());
        assertTrue(batches.getFirst().stream().noneMatch(command -> command.endsWith(" minecraft:air")),
                batches.getFirst().toString());
    }

    @Test
    void dirtiesEverySectionOfTheAreaInOneBatchForEveryTickOfEveryCycle() throws IOException {
        churn(Duration.ofSeconds(5));
        assertEquals(TerrainChurn.CYCLES * TerrainChurn.TICKS_PER_CYCLE, changes().size());
        int rows = (TerrainChurn.FAR - TerrainChurn.NEAR + 1) / 16;
        assertTrue(changes().stream()
                .allMatch(batch -> batch.size() == TerrainChurn.SECTION_FLOORS.size() * rows));
    }

    @Test
    void changesTheBlocksFromOneTickToTheNext() throws IOException {
        churn(Duration.ofSeconds(5));
        assertTrue(changes().get(0).getFirst().endsWith(TerrainChurn.HEAVY.getFirst()));
        assertTrue(changes().get(1).getFirst().endsWith(" minecraft:air"));
    }

    @Test
    void staysWithinTheBlockLimitOfOneFill() throws IOException {
        churn(Duration.ofSeconds(5));
        long blocks = (long) (TerrainChurn.EAST - TerrainChurn.WEST + 1)
                * (TerrainChurn.FAR - TerrainChurn.NEAR + 1) * TerrainChurn.FILLED_LEVELS;
        assertTrue(blocks <= 32768, Long.toString(blocks));
    }

    @Test
    void recordsHowLongEveryCycleTook() throws IOException {
        churn(Duration.ofSeconds(5));
        List<?> cycles = (List<?>) report.get("terrainChurn");
        assertEquals(TerrainChurn.CYCLES, cycles.size());
        for (Object cycle : cycles) {
            Map<String, Object> entry = Json.object(cycle);
            assertTrue(entry.containsKey("millisWaited") && entry.containsKey("changeMillis"),
                    entry.toString());
            assertTrue((long) entry.get("framesDuringChanges") > 0, entry.toString());
        }
    }

    @Test
    void passesWhenTheTerrainIsSlowButFinishes() throws IOException {
        client.framesPerState = 1;
        onChange(TerrainChurn.TICKS_PER_CYCLE,
                () -> client.unreadyStates.set(TerrainChurn.TICKS_PER_CYCLE + 20));
        churn(Duration.ofSeconds(30));
        Map<String, Object> first = Json.object(((List<?>) report.get("terrainChurn")).getFirst());
        assertTrue((int) first.get("framesNotReady") >= 10, first.toString());
    }

    @Test
    void saysTheClientIsTooSlowWhenItHardlyDrawsAFrame() {
        onChange(1, () -> {
            client.framesPerState = 0;
            client.terrainReady = false;
        });
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofMillis(500)));
        assertTrue(failure.getMessage().startsWith(
                "the client draws too slowly to judge the terrain after cycle 1: only "), failure.getMessage());
    }

    @Test
    void recordsTheFramesOfTheWaitThatFailed() {
        onChange(1, () -> {
            client.framesPerState = 100;
            client.terrainReady = false;
        });
        assertThrows(SmokeException.class, () -> churn(Duration.ofMillis(500)));
        Map<String, Object> first = Json.object(((List<?>) report.get("terrainChurn")).getFirst());
        assertTrue((long) first.get("framesWaited") >= TerrainChurn.FRAMES_TO_JUDGE, first.toString());
        assertTrue((int) first.get("framesNotReady") > 0, first.toString());
    }

    @Test
    void passesOnTheReasonWhenTheGameGoesAwayDuringAWait() {
        AtomicInteger waits = new AtomicInteger();
        onWait = () -> {
            if (waits.incrementAndGet() == 2) {
                client.close();
            }
        };
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofSeconds(5)));
        assertTrue(failure.getMessage().startsWith("client GET /harness/state failed: "), failure.getMessage());
        Map<String, Object> first = Json.object(((List<?>) report.get("terrainChurn")).getFirst());
        assertTrue(first.keySet().containsAll(List.of("millisWaited", "framesWaited", "framesNotReady")),
                first.toString());
    }

    @Test
    void keepsTheFirstReasonWhenCleaningUpFailsToo() {
        stopBeingReadyFrom(1);
        failClearing();
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofMillis(500)));
        assertTrue(failure.getMessage().contains("after cycle 1"), failure.getMessage());
        assertEquals("the server is gone", failure.getSuppressed()[0].getMessage());
        assertTrue(batches.getLast().getFirst().endsWith(" minecraft:air"), batches.getLast().toString());
        assertEquals(TerrainChurn.SECTION_FLOORS.size() * 3, batches.getLast().size());
    }

    @Test
    void reportsAFailedCleanUpWhenNothingElseFailed() {
        failClearing();
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofSeconds(5)));
        assertEquals("the server is gone", failure.getMessage());
    }

    private void everyWaitTakes(Duration time) {
        onWait = () -> clock += time.toNanos();
    }

    private int cyclesRun() {
        return ((List<?>) report.get("terrainChurn")).size();
    }

    @Test
    void runsEveryCycleWhenTheyAreQuick() throws IOException {
        everyWaitTakes(Duration.ofSeconds(8));
        churn(Duration.ofSeconds(5));
        assertEquals(TerrainChurn.CYCLES, cyclesRun());
        assertEquals(0, report.get("terrainChurnCyclesSkipped"));
    }

    @Test
    void leavesOutTheRemainingCyclesOnceTheirTimeIsUp() throws IOException {
        everyWaitTakes(Duration.ofSeconds(50));
        churn(Duration.ofSeconds(5));
        assertEquals(3, cyclesRun());
        assertEquals(TerrainChurn.CYCLES - 3, report.get("terrainChurnCyclesSkipped"));
    }

    @Test
    void runsOneCycleHoweverSlowTheClientIs() throws IOException {
        everyWaitTakes(Duration.ofHours(1));
        churn(Duration.ofSeconds(5));
        assertEquals(1, cyclesRun());
        assertEquals(TerrainChurn.CYCLES - 1, report.get("terrainChurnCyclesSkipped"));
    }

    @Test
    void passesWhenManyFramesAreDrawnUnreadyInLittleTime() throws IOException {
        everyLookTakes = Duration.ofMillis(100).toNanos();
        onChange(TerrainChurn.TICKS_PER_CYCLE, () -> {
            client.framesPerState = 100;
            client.unreadyStates.set(10);
        });
        churn(Duration.ofSeconds(30));
        Map<String, Object> first = Json.object(((List<?>) report.get("terrainChurn")).getFirst());
        assertTrue((long) first.get("framesWaited") > TerrainChurn.FRAMES_AT_MOST, first.toString());
    }

    @Test
    void failsOnceManyFramesAreUnreadyForLongEnough() {
        everyLookTakes = Duration.ofSeconds(10).toNanos();
        onChange(1, () -> {
            client.framesPerState = 100;
            client.terrainReady = false;
        });
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofSeconds(60)));
        assertTrue(failure.getMessage().startsWith("the terrain verdict never finishes after cycle 1: "),
                failure.getMessage());
        assertTrue(!failure.getMessage().contains("timed out"), failure.getMessage());
    }

    @Test
    void waitsOnWhileTheUnreadyFramesAreFewHoweverLongItTakes() throws IOException {
        everyLookTakes = Duration.ofSeconds(10).toNanos();
        onChange(TerrainChurn.TICKS_PER_CYCLE, () -> {
            client.framesPerState = 1;
            client.unreadyStates.set(20);
        });
        churn(Duration.ofSeconds(30));
        assertTrue(report.containsKey("terrainChurnCleared"), report.toString());
    }

    @Test
    void namesTheCycleAfterWhichTheTerrainNeverFinishes() {
        onChange(2 * TerrainChurn.TICKS_PER_CYCLE + 1, () -> {
            client.framesPerState = 100;
            client.terrainReady = false;
        });
        SmokeException failure = assertThrows(SmokeException.class, () -> churn(Duration.ofMillis(500)));
        assertTrue(failure.getMessage().startsWith("the terrain verdict never finishes after cycle 3"),
                failure.getMessage());
    }

    @Test
    void clearsEveryBlockItPlacedWhenItFails() {
        stopBeingReadyFrom(1);
        assertThrows(SmokeException.class, () -> churn(Duration.ofMillis(500)));
        List<List<String>> clearing = batches.subList(batches.size() - 2, batches.size());
        assertTrue(clearing.stream().flatMap(List::stream).allMatch(command -> command.endsWith(" minecraft:air")),
                clearing.toString());
        assertEquals(TerrainChurn.SECTION_FLOORS.size(), clearing.getFirst().size());
    }

    @Test
    void waitsForTheViewOnlyOnceTheBlocksAreGone() throws IOException {
        churn(Duration.ofSeconds(5));
        assertEquals("settle", transport.log.getLast());
        assertTrue(batches.getLast().getFirst().endsWith(" minecraft:air"));
    }
}
