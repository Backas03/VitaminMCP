package moe.vitamin.minecraft.mcp.agent.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import java.util.stream.LongStream;
import moe.vitamin.minecraft.mcp.contract.EventRecord;
import moe.vitamin.minecraft.mcp.contract.LogEntry;
import moe.vitamin.minecraft.mcp.contract.LogLevel;
import moe.vitamin.minecraft.mcp.contract.WaitCondition;
import moe.vitamin.minecraft.mcp.contract.WaitResult;
import org.junit.jupiter.api.Test;

class WaitForServiceTest {

    private static final WaitCondition ONLINE =
            new WaitCondition(WaitCondition.PLAYER_ONLINE, Map.of("name", "Backas"));

    private final SequencedRingBuffer<EventRecord> events = new SequencedRingBuffer<>(1024);
    private final SequencedRingBuffer<LogEntry> logs = new SequencedRingBuffer<>(1024);
    private final WaitForService service =
            new WaitForService(null, events, logs, HighFrequencyEvents.defaults());

    @Test
    void aTimeoutCarriesTheNewestEventsAndLinesUpToTheLimit() {
        for (int i = 0; i < 100; i++) {
            happened("PlayerJoinEvent", "Backas");
            happened("CreatureSpawnEvent", null);
            logged();
        }

        for (int limit : new int[] {0, 1, 10, 40}) {
            WaitResult result = service.timedOut(ONLINE, 5L, 1, limit);

            assertFalse(result.matched());
            assertEquals(LongStream.range(100 - limit, 100).map(i -> 2 * i).boxed().toList(),
                    result.recentEvents().stream().map(EventRecord::sequence).toList());
            assertEquals(LongStream.range(100 - limit, 100).boxed().toList(),
                    result.recentLogs().stream().map(LogEntry::sequence).toList());
        }
    }

    @Test
    void aTimeoutOnAQuietServerCarriesWhatThereIs() {
        assertEquals(List.of(), service.timedOut(ONLINE, 5L, 1, 10).recentLogs());

        happened("PlayerQuitEvent", "Backas");
        logged();

        WaitResult result = service.timedOut(ONLINE, 5L, 1, 10);
        assertEquals(1, result.recentEvents().size());
        assertEquals(1, result.recentLogs().size());
    }

    private void happened(String type, String player) {
        events.append(sequence ->
                new EventRecord(sequence, 1_000L + sequence, type, player, false, Map.of()));
    }

    private void logged() {
        logs.append(sequence -> new LogEntry(
                sequence, 1_000L + sequence, LogLevel.INFO, "Server", "line " + sequence, null));
    }
}
