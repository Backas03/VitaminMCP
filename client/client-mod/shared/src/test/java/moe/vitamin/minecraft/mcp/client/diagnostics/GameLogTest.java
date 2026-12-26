package moe.vitamin.minecraft.mcp.client.diagnostics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import moe.vitamin.minecraft.mcp.client.access.Stay;
import moe.vitamin.minecraft.mcp.client.access.Visit;
import moe.vitamin.minecraft.mcp.client.access.Visits;
import moe.vitamin.minecraft.mcp.client.control.Refusal;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.Log;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics.LogLine;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import org.junit.jupiter.api.Test;

class GameLogTest {

    private static final String GAME = "0b7f";

    private final Stay here = Visits.on(3, Visit.Access.ALLOWED);
    private final GameLog log = new GameLog(GAME);

    @Test
    void readsOnFromTheCursorItGave() {
        assertEquals(new Log(List.of(), "client-0b7f:0", false, 0), log.read(DiagnosticsQuery.latest()));
        write(5);
        Log first = log.read(new DiagnosticsQuery(null, null, 2));
        assertEquals(List.of(0L, 1L), sequences(first));
        assertTrue(first.truncated());
        assertEquals("client-0b7f:2", first.nextCursor());

        Log second = log.read(after(first, 3));
        assertEquals(List.of(2L, 3L, 4L), sequences(second));
        assertFalse(second.truncated());
        Log end = log.read(after(second, 3));
        assertEquals(new Log(List.of(), "client-0b7f:5", false, 0), end);

        write(1);
        assertEquals(List.of(5L), sequences(log.read(after(end, 3))));
    }

    @Test
    void saysHowManyLinesWerePushedOutBehindTheCursor() {
        write(10);
        Log seen = log.read(DiagnosticsQuery.latest());
        write(GameLog.MOST_LINES + 25);
        Log next = log.read(after(seen, 1));
        assertEquals(25, next.dropped());
        assertEquals(List.of(35L), sequences(next));
        assertTrue(next.truncated());
        assertEquals(0, log.read(after(next, 200)).dropped());
        assertEquals(35, sequences(log.read(new DiagnosticsQuery(null, null, 1))).getFirst());
        assertEquals(0, log.read(DiagnosticsQuery.latest()).dropped());
    }

    @Test
    void startsAtTheTimeItWasGiven() {
        for (long time : new long[] {100, 200, 300, 250}) {
            log.add(here, time, "info", "game", "at " + time, null);
        }
        assertEquals(List.of(1L, 2L, 3L), sequences(log.read(new DiagnosticsQuery(null, 200L, 50))));
        assertEquals(List.of(2L, 3L), sequences(log.read(new DiagnosticsQuery(null, 201L, 50))));
        assertEquals(new Log(List.of(), "client-0b7f:4", false, 0), log.read(new DiagnosticsQuery(null, 301L, 50)));
    }

    @Test
    void refusesACursorThatIsAheadOfTheLog() {
        write(2);
        DiagnosticsQuery ahead = new DiagnosticsQuery(new ClientLogCursor(GAME, 3), null, 50);
        assertEquals("bad_request", assertThrows(Refusal.class, () -> log.read(ahead)).code());
    }

    @Test
    void hidesTheLinesOfAServerThatIsNoLongerAllowed() {
        Stay first = Visits.on(1, Visit.Access.ALLOWED);
        log.add(first, 100, "warn", "game", "secret", "secret");
        log.add(here, 200, "warn", "game", "shown", null);
        assertEquals(2, log.read(DiagnosticsQuery.latest()).items().size());
        Visits.judge(first.visit(), Visit.Access.NOT_LISTED);
        assertEquals(new Log(List.of(new LogLine(1, 200, 3, "warn", "game", "shown", null)), "client-0b7f:2", false, 0),
                log.read(DiagnosticsQuery.latest()));
    }

    private void write(int lines) {
        for (int i = 0; i < lines; i++) {
            log.add(here, 1_000, "info", "game", "line", null);
        }
    }

    private static DiagnosticsQuery after(Log read, int limit) {
        return new DiagnosticsQuery(ClientLogCursor.parse(read.nextCursor()), null, limit);
    }

    private static List<Long> sequences(Log read) {
        return read.items().stream().map(LogLine::sequence).toList();
    }
}
