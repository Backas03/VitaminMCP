package moe.vitamin.minecraft.mcp.client.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PointerTest {

    @Test
    void pointsWithItsTipAndGrowsWithThePicture() {
        List<Pointer.Run> small = Pointer.at(100, 50, new FrameSize(854, 480));
        List<Pointer.Run> large = Pointer.at(100, 50, new FrameSize(1920, 1080));
        assertEquals(new Pointer.Run(false, 100, 50, 1, 1), small.getFirst());
        assertEquals(new Pointer.Run(false, 100, 50, 2, 2), large.getFirst());
        assertEquals(small.size(), large.size());
        assertTrue(small.stream().anyMatch(Pointer.Run::white));
    }

    @Test
    void neverLeavesThePicture() {
        FrameSize size = new FrameSize(320, 240);
        for (int[] at : new int[][] {{315, 235}, {-4, -4}, {319, 0}, {0, 239}}) {
            List<Pointer.Run> runs = Pointer.at(at[0], at[1], size);
            assertTrue(runs.stream().allMatch(run -> run.x() >= 0 && run.y() >= 0 && run.width() > 0
                    && run.height() > 0 && run.x() + run.width() <= 320 && run.y() + run.height() <= 240),
                    runs.toString());
        }
        assertTrue(Pointer.at(400, 10, size).isEmpty());
        assertTrue(Pointer.at(10, -100, size).isEmpty());
    }
}
