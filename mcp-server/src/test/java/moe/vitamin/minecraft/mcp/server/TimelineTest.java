package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;
import org.junit.jupiter.api.Test;

class TimelineTest {

    @Test
    void everyTickShowsTheNewestPictureThatWasThereByThen() {
        assertEquals(List.of(0, 1, 2, 3), shown(30, 133, 0, 33, 40, 100));
        assertEquals(List.of(0, 0, 1, 1, 2), shown(30, 166, 0, 34, 133));
        assertEquals(List.of(0, 3), shown(10, 199, 0, 33, 40, 100));
    }

    @Test
    void theLastPictureStaysUntilTheRecordingEnded() {
        assertEquals(List.of(0, 1, 1, 1, 1, 1, 1, 1, 1, 1), shown(10, 1_000, 0, 100));
        assertEquals(375, shown(30, 12_480, 0).size());
        assertEquals(1_800, shown(30, 60_000, 0).size());
    }

    @Test
    void thereIsAtLeastOneTick() {
        assertEquals(List.of(0), shown(30, 0, 0));
        assertEquals(List.of(0), shown(10, 1, 0));
    }

    @Test
    void whatComesAfterTheLastTickIsStillReadSoThatABreakIsNoticed() {
        ClientLink.Frames breaking = new ClientLink.Frames() {
            private int read;

            @Override
            public RecordedFrame next() {
                if (read == 3) {
                    throw new IllegalStateException("broke off");
                }
                return new RecordedFrame(read++ * 33, new byte[] {1});
            }

            @Override
            public void close() {
            }
        };
        Timeline timeline = new Timeline(breaking, 30, 10);
        timeline.next();
        assertThrows(IllegalStateException.class, timeline::next);
    }

    private static List<Integer> shown(int perSecond, long millis, int... times) {
        Timeline timeline = new Timeline(new Film(IntStream.range(0, times.length)
                .mapToObj(i -> new RecordedFrame(times[i], new byte[] {(byte) i})).toList()),
                perSecond, millis);
        List<Integer> shown = new ArrayList<>();
        byte[] picture = timeline.next();
        while (picture != null) {
            shown.add((int) picture[0]);
            picture = timeline.next();
        }
        assertNull(timeline.next());
        return shown;
    }
}
