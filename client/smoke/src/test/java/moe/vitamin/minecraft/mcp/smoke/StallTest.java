package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class StallTest {

    private static final String PLAYER = "MarkerClient";
    private static final String LINE = ServerLines.stalls(PLAYER);

    private final Joins joins = new Joins();
    private final List<String> told = new ArrayList<>();
    private final Stall stall = new Stall(told::add);
    private final List<FakeClient> games = new ArrayList<>();

    @AfterEach
    void stop() {
        games.forEach(FakeClient::close);
    }

    private RunningClient game() {
        try {
            FakeClient game = new FakeClient(number -> Screens.titleScreen());
            games.add(game);
            return game.running();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private List<Integer> quits() {
        return games.stream().map(game -> game.quits).toList();
    }

    private Stall.Arrival failing(RuntimeException... failures) {
        return client -> {
            if (games.size() <= failures.length) {
                throw failures[games.size() - 1];
            }
        };
    }

    private static JoinStalled stalled() {
        return new JoinStalled(PLAYER, LINE);
    }

    @Test
    void startsOneGameWhenItArrives() throws IOException {
        try (RunningClient client = stall.arrived(joins, PLAYER, this::game, failing())) {
            assertEquals(games.getFirst().instanceId, client.instanceId());
        }
        assertEquals(List.of(1), quits());
        assertEquals(List.of(), told);
    }

    @Test
    void closesTheGameThatStalledAndStartsAnother() throws IOException {
        try (RunningClient client = stall.arrived(joins, PLAYER, this::game, failing(stalled()))) {
            assertEquals(games.getLast().instanceId, client.instanceId());
            assertEquals(List.of(1, 0), quits());
        }
        assertEquals(List.of(LINE), told);
    }

    @Test
    void failsAtTheSecondStallAndLeavesNoGameOpen() {
        JoinStalled second = stalled();

        assertSame(second, assertThrows(JoinStalled.class,
                () -> stall.arrived(joins, PLAYER, this::game, failing(stalled(), second))));
        assertEquals(List.of(1, 1), quits());
        assertEquals(List.of(LINE), told);
    }

    @Test
    void failsAtAStallOfALaterGameOfTheSameRun() throws IOException {
        stall.arrived(joins, PLAYER, this::game, failing(stalled())).close();

        assertThrows(JoinStalled.class, () -> stall.arrived(joins, PLAYER, this::game, client -> {
            throw stalled();
        }));
        assertEquals(List.of(1, 1, 1), quits());
        assertEquals(List.of(LINE), told);
    }

    @Test
    void aStallFromBeforeTheGameStartedIsNotItsOwn() throws IOException {
        joins.read(LINE);

        stall.arrived(joins, PLAYER, this::game, client -> joins.requireNoStall(PLAYER)).close();

        assertEquals(List.of(1), quits());
        assertEquals(List.of(), told);
    }

    @Test
    void doesNotStartAgainAfterAnotherFailure() {
        SmokeException failure = new SmokeException("timed out after 300s waiting for the client to be in the world");

        assertSame(failure, assertThrows(SmokeException.class, () -> stall.arrived(joins, PLAYER, this::game, failing(failure))));
        assertEquals(List.of(1), quits());
        assertEquals(List.of(), told);
    }

    @Test
    void failsWithWhateverStopsTheSecondGame() {
        SmokeException failure = new SmokeException("the client process exited before joining");

        assertSame(failure, assertThrows(SmokeException.class,
                () -> stall.arrived(joins, PLAYER, this::game, failing(stalled(), failure))));
        assertEquals(List.of(1, 1), quits());
        assertEquals(List.of(LINE), told);
    }
}
