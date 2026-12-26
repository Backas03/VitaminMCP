package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class DrawnNumber {

    private static final int COLUMNS = 3;
    private static final int ROWS = 5;
    private static final int[][] SEGMENTS = {{1, 0}, {2, 1}, {2, 3}, {1, 4}, {0, 3}, {0, 1}, {1, 2}};
    private static final Map<String, Integer> SEVEN_SEGMENTS = Map.of(
            "1111110", 0,
            "1101101", 2,
            "1111001", 3,
            "0110011", 4,
            "1011011", 5,
            "1011111", 6,
            "1110000", 7,
            "1111111", 8,
            "1111011", 9,
            "1001011", 1);

    private final BufferedImage image;
    private final int left;
    private final int top;
    private final int behind;
    private int width;
    private int height;

    private DrawnNumber(BufferedImage image, MenuPicture.Area area) {
        this.image = image;
        left = area.x();
        top = area.y();
        behind = image.getRGB(left, top);
        while (width < area.width() && image.getRGB(left + width, top) == behind) {
            width++;
        }
        while (height < area.height() && image.getRGB(left, top + height) == behind) {
            height++;
        }
    }

    static String on(BufferedImage image, MenuPicture.Area area) {
        return new DrawnNumber(image, area).read();
    }

    private String read() {
        int first = height;
        int last = -1;
        for (int y = 0; y < height; y++) {
            if (inked(0, width, y, y + 1)) {
                first = Math.min(first, y);
                last = y;
            }
        }
        StringBuilder number = new StringBuilder();
        for (int[] digit : digits()) {
            StringBuilder lit = new StringBuilder();
            for (int[] segment : SEGMENTS) {
                int x = digit[0] + (2 * segment[0] + 1) * (digit[1] - digit[0]) / (2 * COLUMNS);
                int y = first + (2 * segment[1] + 1) * (last + 1 - first) / (2 * ROWS);
                lit.append(ink(x, y) ? '1' : '0');
            }
            Integer known = SEVEN_SEGMENTS.get(lit.toString());
            number.append(known == null ? "?" : known.toString());
        }
        return number.toString();
    }

    private List<int[]> digits() {
        List<int[]> digits = new ArrayList<>();
        int start = -1;
        for (int x = 0; x <= width; x++) {
            boolean inked = x < width && inked(x, x + 1, 0, height);
            if (inked && start < 0) {
                start = x;
            } else if (!inked && start >= 0) {
                digits.add(new int[] {start, x});
                start = -1;
            }
        }
        return digits;
    }

    private boolean inked(int fromX, int toX, int fromY, int toY) {
        for (int y = fromY; y < toY; y++) {
            for (int x = fromX; x < toX; x++) {
                if (ink(x, y)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean ink(int x, int y) {
        return image.getRGB(left + x, top + y) != behind;
    }
}
