package moe.vitamin.minecraft.mcp.contract.client;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class RecordingTest {

    @Test
    void lastsFromOneSecondToOneMinute() {
        assertEquals(1_000, new RecordRequest(1_000).maxMillis());
        assertEquals(60_000, new RecordRequest(60_000).maxMillis());
        assertThrows(IllegalArgumentException.class, () -> new RecordRequest(999));
        assertThrows(IllegalArgumentException.class, () -> new RecordRequest(60_001));
    }

    @Test
    void isRunningOrSaysWhyItEnded() {
        assertThrows(IllegalArgumentException.class,
                () -> new Recording("a", true, Recording.ENDED_STOPPED, 2, 2, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Recording("a", false, null, 2, 2, 0, 0, 0, 0));
    }

    @Test
    void framesComeBackAsTheyWereWritten() throws IOException {
        byte[] large = new byte[70_000];
        Arrays.fill(large, (byte) 0xAB);
        byte[] written = written(new RecordedFrame(0, new byte[] {1, 2, 3}), new RecordedFrame(59_999, large));

        assertEquals(2 * RecordedFrame.HEADER_BYTES + 3 + large.length, written.length);
        DataInputStream in = stream(written);
        RecordedFrame first = RecordedFrame.read(in);
        RecordedFrame second = RecordedFrame.read(in);
        assertEquals(0, first.millis());
        assertArrayEquals(new byte[] {1, 2, 3}, first.jpeg());
        assertEquals(59_999, second.millis());
        assertArrayEquals(large, second.jpeg());
        assertNull(RecordedFrame.read(in));
    }

    @Test
    void aBrokenOffRecordingIsNotTakenForAWholeOne() throws IOException {
        byte[] whole = written(new RecordedFrame(5, new byte[] {1, 2, 3}));
        for (int length = 1; length < whole.length; length++) {
            byte[] part = Arrays.copyOf(whole, length);
            assertThrows(EOFException.class, () -> RecordedFrame.read(stream(part)), length + " bytes");
        }
    }

    @Test
    void refusesLengthsThatNoFrameHas() {
        for (int[] header : new int[][] {{0, 0}, {0, -1}, {-1, 3}, {0, RecordedFrame.MAX_JPEG_BYTES + 1}}) {
            byte[] bytes = ByteBuffer.allocate(16).putInt(header[0]).putInt(header[1]).array();
            assertThrows(IOException.class, () -> RecordedFrame.read(stream(bytes)), Arrays.toString(header));
        }
    }

    private static byte[] written(RecordedFrame... frames) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (RecordedFrame frame : frames) {
            frame.write(new DataOutputStream(bytes));
        }
        return bytes.toByteArray();
    }

    private static DataInputStream stream(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }
}
