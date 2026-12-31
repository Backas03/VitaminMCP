package moe.vitamin.minecraft.mcp.client.record;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FrameSizeTest {

    @Test
    void keepsTheWindowsSizeUpToFullHd() {
        assertEquals(new FrameSize(854, 480), FrameSize.of(854, 480));
        assertEquals(new FrameSize(1920, 1080), FrameSize.of(1920, 1080));
        assertEquals(new FrameSize(1920, 1080), FrameSize.of(3840, 2160));
        assertEquals(new FrameSize(1920, 1080), FrameSize.of(2560, 1440));
    }

    @Test
    void keepsTheShapeOfTheWindowAndEvenSides() {
        assertEquals(new FrameSize(1920, 804), FrameSize.of(3440, 1440));
        assertEquals(new FrameSize(608, 1080), FrameSize.of(1080, 1920));
        assertEquals(new FrameSize(852, 478), FrameSize.of(853, 479));
        assertEquals(new FrameSize(2, 2), FrameSize.of(1, 1));
    }

    @Test
    void aWindowThatChangesItsShapeStillFitsIntoTheRecording() {
        FrameSize recording = new FrameSize(1280, 720);
        assertEquals(new FrameSize(1280, 720), recording.shown(1920, 1080));
        assertEquals(new FrameSize(720, 720), recording.shown(500, 500));
        assertEquals(new FrameSize(1280, 360), recording.shown(3000, 844));
        assertEquals(new FrameSize(1280, 1), recording.shown(10_000, 1));
    }

    @Test
    void noWindowGetsBarsOfOneLine() {
        for (int width = 320; width < 4_000; width += 2) {
            for (int height : new int[] {240, 480, 720, 1_008, 1_080, 1_234, 1_440, 2_160}) {
                FrameSize size = FrameSize.of(width, height);
                FrameSize shown = size.shown(width, height);
                assertEquals(size, shown, width + "x" + height);
                if (width <= 1_920 && height <= 1_080) {
                    assertEquals(new FrameSize(width, height), size);
                }
            }
        }
    }
}
