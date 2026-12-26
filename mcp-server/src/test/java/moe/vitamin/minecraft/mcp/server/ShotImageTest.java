package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.DeflaterOutputStream;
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

        ShotImage.Shown shown = ShotImage.shown(png, ShotImage.decode(png), null, List.of());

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
                ShotImage.shown(png(image), image, new ShotImage.Region(7, 3, 2, 2), List.of());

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
    void aBloatedTextChunkIsNeverUnpacked() throws IOException {
        byte[] plain = png(4, 4);
        byte[] bomb = chunk("zTXt", compressedText(768));
        int afterHeader = 8 + 25;
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        png.write(plain, 0, afterHeader);
        png.write(bomb);
        png.write(plain, afterHeader, plain.length - afterHeader);
        assertTrue(png.size() < 2_000_000, "size " + png.size());

        assertEquals(4, ShotImage.decode(png.toByteArray()).getWidth());
    }

    private static byte[] compressedText(int mebibytes) throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        data.write(new byte[] {'k', 0, 0});
        byte[] block = new byte[1024 * 1024];
        try (DeflaterOutputStream deflate = new DeflaterOutputStream(data)) {
            for (int i = 0; i < mebibytes; i++) {
                deflate.write(block);
            }
        }
        return data.toByteArray();
    }

    private static byte[] chunk(String type, byte[] data) throws IOException {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeInt(data.length);
        out.write(name);
        out.write(data);
        out.writeInt((int) crc.getValue());
        return bytes.toByteArray();
    }

    @Test
    void worksWithoutADisplay() {
        ShotImage.headless();

        assertEquals("true", System.getProperty("java.awt.headless"));
    }

    private static ShotImage.Shown shown(int width, int height, ShotImage.Region region)
            throws IOException {
        byte[] png = png(width, height);
        return ShotImage.shown(png, ShotImage.decode(png), region, List.of());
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
