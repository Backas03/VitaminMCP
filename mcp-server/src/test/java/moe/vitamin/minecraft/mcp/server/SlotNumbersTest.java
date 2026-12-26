package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;
import org.junit.jupiter.api.Test;

class SlotNumbersTest {

    private static final int BACKGROUND = 0x406080;

    @Test
    void aNumberIsDrawnInsideTheTopLeftOfItsSlot() throws IOException {
        BufferedImage sent = sent(200, 100, null, new SlotArea(13, 40, 20, 18, 18));

        assertEquals("+".repeat(18), row(sent, 40, 37, 18));
        assertArrayEquals(new String[] {
            ".........",
            "..#..###.",
            ".##....#.",
            "..#..###.",
            "..#....#.",
            ".###.###.",
            ".........",
        }, rows(sent, 40, 20, 9, 7));
        assertBorder(sent, 40, 20, 18, 18);
        assertEquals(BACKGROUND, at(sent, 39, 25));
        assertEquals(BACKGROUND, at(sent, 58, 25));
        assertEquals(BACKGROUND, at(sent, 50, 30));
    }

    @Test
    void numbersFollowTheScaleOfTheImageThatIsSent() throws IOException {
        BufferedImage sent = sent(1920, 1080, null, new SlotArea(7, 624, 270, 54, 54));

        assertEquals(1280, sent.getWidth());
        assertBorder(sent, 416, 180, 36, 36);
        assertArrayEquals(new String[] {
            "..........",
            "..........",
            "..######..",
            "..######..",
            "......##..",
            "......##..",
            "......##..",
            "......##..",
            "......##..",
            "......##..",
            "......##..",
            "......##..",
            "..........",
            "..........",
        }, rows(sent, 416, 180, 10, 14));
    }

    @Test
    void numbersFollowTheRegionAndItsScale() throws IOException {
        SlotArea slot = new SlotArea(54, 1_000, 600, 32, 32);

        BufferedImage cropped = sent(3840, 2160, new ShotImage.Region(990, 580, 200, 100), slot);
        assertEquals(200, cropped.getWidth());
        assertBorder(cropped, 10, 20, 32, 32);

        BufferedImage shrunk = sent(3840, 2160, new ShotImage.Region(488, 88, 2560, 1440), slot);
        assertEquals(1280, shrunk.getWidth());
        assertBorder(shrunk, 256, 256, 16, 16);
        assertArrayEquals(new String[] {
            ".........",
            ".###.#.#.",
            ".#...#.#.",
            ".###.###.",
            "...#...#.",
            ".###...#.",
            ".........",
        }, rows(shrunk, 256, 256, 9, 7));
    }

    @Test
    void aSlotOutsideTheRegionIsNotDrawnAndOneOnItsEdgeKeepsItsNumber() throws IOException {
        ShotImage.Region region = new ShotImage.Region(100, 100, 50, 50);

        BufferedImage outside = sent(400, 400, region, new SlotArea(1, 60, 100, 40, 40),
                new SlotArea(2, 150, 100, 40, 40), new SlotArea(3, 100, 40, 40, 60),
                new SlotArea(4, Integer.MAX_VALUE, 0, Integer.MAX_VALUE, 40),
                new SlotArea(5, 100, 100, 0, 40));
        for (int x = 0; x < 50; x++) {
            for (int y = 0; y < 50; y++) {
                assertEquals(BACKGROUND, at(outside, x, y), x + "," + y);
            }
        }

        BufferedImage edge = sent(400, 400, region, new SlotArea(1, 92, 110, 18, 18));
        assertArrayEquals(new String[] {
            "..#..",
            ".##..",
            "..#..",
            "..#..",
            ".###.",
        }, rows(edge, 0, 11, 5, 5));
        assertEquals(SlotNumbers.BORDER, at(edge, 9, 20));
    }

    @Test
    void aNumberNeverCoversTheSlotBesideIt() throws IOException {
        BufferedImage image = plain(3840, 2160);
        SlotArea[] row = new SlotArea[4];
        for (int i = 0; i < row.length; i++) {
            row[i] = new SlotArea(98 + i, 300 + i * 36, 600, 36, 36);
        }

        ShotImage.Shown whole = ShotImage.shown(png(image), image, null, List.of(row));
        BufferedImage sent = ShotImage.decode(whole.png());
        assertEquals(1280, sent.getWidth());
        assertEquals(2, whole.unnumbered());
        for (int i = 0; i < row.length; i++) {
            int left = 100 + i * 12;
            assertEquals(i < 2 ? 9 * 7 : 0, labelled(sent, left, 200, 12, 12), "slot " + i);
            assertEquals(SlotNumbers.BORDER, at(sent, left + 11, 200), "slot " + i);
        }
        assertEquals(2 * 9 * 7, labelled(sent, 0, 0, sent.getWidth(), sent.getHeight()));

        ShotImage.Region region = new ShotImage.Region(290, 590, 200, 60);
        ShotImage.Shown close = ShotImage.shown(png(image), image, region, List.of(row));
        assertEquals(0, close.unnumbered());
        BufferedImage cropped = ShotImage.decode(close.png());
        for (int i = 0; i < row.length; i++) {
            assertTrue(labelled(cropped, 10 + i * 36, 10, 36, 36) > 0, "slot " + i);
        }
    }

    @Test
    void aNumberThatFitsAcrossButNotDownIsLeftOut() throws IOException {
        BufferedImage image = plain(200, 100);
        ShotImage.Shown shown = ShotImage.shown(png(image), image, null, List.of(
                new SlotArea(1, 40, 20, 18, 6), new SlotArea(2, 40, 26, 18, 18)));

        assertEquals(1, shown.unnumbered());
        BufferedImage sent = ShotImage.decode(shown.png());
        assertEquals(0, labelled(sent, 40, 20, 18, 6));
        assertEquals(5 * 7, labelled(sent, 40, 26, 18, 18));
    }

    @Test
    void everyNumberASlotCanHaveLooksDifferent() throws IOException {
        Set<String> seen = new HashSet<>();
        for (int number = 0; number < 200; number++) {
            seen.add(String.join("\n",
                    rows(sent(60, 60, null, new SlotArea(number, 10, 10, 18, 18)), 10, 10, 13, 7)));
        }
        assertEquals(200, seen.size());
    }

    @Test
    void theOriginalIsNeverDrawnOn() throws IOException {
        BufferedImage original = plain(200, 100);
        byte[] png = png(original);
        byte[] before = png.clone();

        ShotImage.Shown shown = ShotImage.shown(
                png, original, null, List.of(new SlotArea(1, 0, 0, 32, 32)));

        assertArrayEquals(before, png);
        assertTrue(shown.png() != png);
        assertEquals(BACKGROUND, at(original, 0, 0));
        assertEquals(1.0, shown.scale());
    }

    private static void assertBorder(BufferedImage image, int x, int y, int width, int height) {
        assertEquals(SlotNumbers.BORDER, at(image, x + width - 1, y), "top right");
        assertEquals(SlotNumbers.BORDER, at(image, x, y + height - 1), "bottom left");
        assertEquals(SlotNumbers.BORDER, at(image, x + width - 1, y + height - 1), "bottom right");
        assertEquals(SlotNumbers.BORDER, at(image, x + width - 1, y + height / 2), "right side");
        assertEquals(BACKGROUND, at(image, x + width, y + height / 2), "right of it");
        assertEquals(BACKGROUND, at(image, x + width / 2, y + height), "below it");
        assertEquals(BACKGROUND, at(image, x + width - 2, y + height - 2), "inside it");
    }

    private static BufferedImage sent(
            int width, int height, ShotImage.Region region, SlotArea... slots) throws IOException {
        BufferedImage image = plain(width, height);
        return ShotImage.decode(
                ShotImage.shown(png(image), image, region, List.of(slots)).png());
    }

    private static BufferedImage plain(int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                image.setRGB(x, y, BACKGROUND);
            }
        }
        return image;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }

    private static int at(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) & 0xFFFFFF;
    }

    private static int labelled(BufferedImage image, int x, int y, int width, int height) {
        int pixels = 0;
        for (int i = 0; i < width; i++) {
            for (int j = 0; j < height; j++) {
                int colour = at(image, x + i, y + j);
                if (colour == SlotNumbers.DIGIT || colour == SlotNumbers.BEHIND) {
                    pixels++;
                }
            }
        }
        return pixels;
    }

    private static String[] rows(BufferedImage image, int x, int y, int width, int height) {
        String[] rows = new String[height];
        for (int i = 0; i < height; i++) {
            rows[i] = row(image, x, y + i, width);
        }
        return rows;
    }

    private static String row(BufferedImage image, int x, int y, int width) {
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < width; i++) {
            int colour = at(image, x + i, y);
            row.append(colour == SlotNumbers.DIGIT ? '#'
                    : colour == SlotNumbers.BEHIND ? '.'
                    : colour == SlotNumbers.BORDER ? '+' : '?');
        }
        return row.toString();
    }
}
