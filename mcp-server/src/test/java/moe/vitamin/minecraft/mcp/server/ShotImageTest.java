package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ShotImageTest {

    @Test
    void shrinksTheLongSideTo1280() throws IOException {
        ShotImage.Shown shown = shown(1920, 1080, null);

        assertEquals(1280, shown.width());
        assertEquals(720, shown.height());
        assertEquals(1280.0 / 1920, shown.scale());
        assertDecodes(shown, 1280, 720);
    }

    @Test
    void shrinksATallImageByItsHeight() throws IOException {
        assertDecodes(shown(600, 2560, null), 300, 1280);
    }

    @Test
    void sendsASmallImageAsItIs() throws IOException {
        byte[] png = png(854, 480);

        ShotImage.Shown shown = ShotImage.shown(png, ShotImage.decode(png), null);

        assertSame(png, shown.png());
        assertEquals(1.0, shown.scale());
    }

    @Test
    void cropsInOriginalPixelsAndNeverEnlarges() throws IOException {
        ShotImage.Shown small = shown(1920, 1080, new ShotImage.Region(100, 50, 200, 80));
        assertDecodes(small, 200, 80);
        assertEquals(1.0, small.scale());
        assertEquals(new ShotImage.Region(100, 50, 200, 80), small.region());

        assertDecodes(shown(3840, 2160, new ShotImage.Region(1280, 0, 2560, 1440)), 1280, 720);
    }

    @Test
    void cropTakesThePixelsAsked() throws IOException {
        BufferedImage image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        image.setRGB(7, 3, 0xFF0000);

        ShotImage.Shown shown =
                ShotImage.shown(png(image), image, new ShotImage.Region(7, 3, 2, 2));

        assertEquals(0xFFFF0000, ShotImage.decode(shown.png()).getRGB(0, 0));
    }

    @Test
    void refusesARegionThatLeavesTheOriginal() {
        for (ShotImage.Region region : new ShotImage.Region[] {
                new ShotImage.Region(-1, 0, 10, 10), new ShotImage.Region(0, 0, 0, 10),
                new ShotImage.Region(95, 0, 10, 10), new ShotImage.Region(0, 95, 10, 10),
                new ShotImage.Region(1, 0, Integer.MAX_VALUE, 1)}) {
            assertThrows(IllegalArgumentException.class, () -> shown(100, 100, region));
        }
    }

    @Test
    void worksWithoutADisplay() {
        ShotImage.headless();

        assertEquals("true", System.getProperty("java.awt.headless"));
    }

    private static ShotImage.Shown shown(int width, int height, ShotImage.Region region)
            throws IOException {
        byte[] png = png(width, height);
        return ShotImage.shown(png, ShotImage.decode(png), region);
    }

    private static void assertDecodes(ShotImage.Shown shown, int width, int height) {
        BufferedImage image = ShotImage.decode(shown.png());
        assertEquals(width, image.getWidth());
        assertEquals(height, image.getHeight());
    }

    private static byte[] png(int width, int height) throws IOException {
        return png(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB));
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        return bytes.toByteArray();
    }
}
