package moe.vitamin.minecraft.mcp.client.record;

import java.util.ArrayList;
import java.util.List;

public final class Pointer {

    public record Run(boolean white, int x, int y, int width, int height) {
    }

    private static final int HEIGHT_PER_SCALE = 540;
    private static final String[] SHAPE = {
            "#",
            "##",
            "#.#",
            "#..#",
            "#...#",
            "#....#",
            "#.....#",
            "#......#",
            "#.......#",
            "#........#",
            "#.........#",
            "#......#####",
            "#...#..#",
            "#..# #..#",
            "#.#  #..#",
            "##    #..#",
            "      #..#",
            "       ##"};

    private Pointer() {
    }

    public static List<Run> at(int x, int y, FrameSize size) {
        int scale = Math.max(1, Math.round((float) size.height() / HEIGHT_PER_SCALE));
        List<Run> runs = new ArrayList<>();
        for (int row = 0; row < SHAPE.length; row++) {
            String line = SHAPE[row];
            for (int from = 0; from < line.length(); ) {
                char kind = line.charAt(from);
                int to = from + 1;
                while (to < line.length() && line.charAt(to) == kind) {
                    to++;
                }
                if (kind != ' ') {
                    add(runs, kind == '.', x + from * scale, y + row * scale, (to - from) * scale, scale, size);
                }
                from = to;
            }
        }
        return runs;
    }

    private static void add(List<Run> runs, boolean white, int x, int y, int width, int height, FrameSize size) {
        int left = Math.max(0, x);
        int top = Math.max(0, y);
        int right = Math.min(size.width(), x + width);
        int bottom = Math.min(size.height(), y + height);
        if (left < right && top < bottom) {
            runs.add(new Run(white, left, top, right - left, bottom - top));
        }
    }
}
