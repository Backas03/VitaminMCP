package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GifTest {

    @TempDir
    Path temp;

    private record Picture(BufferedImage image, int hundredths, boolean forever) {
    }

    @Test
    void showsEveryPictureInOrderAndAsLongAsTheRecordingWas() throws IOException {
        Color[] colours = IntStream.range(0, 40)
                .mapToObj(i -> new Color(6 * i, 250 - 6 * i, i % 2 == 0 ? 40 : 200))
                .toArray(Color[]::new);

        List<Picture> pictures = gif(64, 36, 4_050, Film.of(64, 36, 100, colours));

        assertEquals(40, pictures.size());
        assertEquals(405, pictures.stream().mapToInt(Picture::hundredths).sum());
        assertTrue(pictures.getFirst().forever());
        for (int i = 0; i < colours.length; i++) {
            BufferedImage image = pictures.get(i).image();
            assertEquals(64, image.getWidth());
            assertEquals(36, image.getHeight());
            assertClose(colours[i], image.getRGB(30, 20), 4);
        }
    }

    @Test
    void aPictureThatDidNotChangeStaysLongerInsteadOfComingAgain() throws IOException {
        List<Picture> pictures = gif(32, 32, 1_000, Film.of(32, 32, 200,
                Color.RED, Color.RED, Color.BLUE, Color.BLUE, Color.RED));

        assertEquals(List.of(40, 40, 20),
                pictures.stream().map(Picture::hundredths).toList());
        assertClose(Color.BLUE, pictures.get(1).image().getRGB(5, 5), 4);
        assertClose(Color.RED, pictures.get(2).image().getRGB(5, 5), 4);
        assertEquals(List.of(300), gif(32, 32, 3_000, Film.of(32, 32, 1, Color.RED))
                .stream().map(Picture::hundredths).toList());
    }

    @Test
    void neverShowsAPictureForNoTimeAtAll() throws IOException {
        assertEquals(List.of(10), gif(32, 32, 0, Film.of(32, 32, 1, Color.RED))
                .stream().map(Picture::hundredths).toList());
        assertEquals(List.of(10, 2), gif(32, 32, 101, Film.of(32, 32, 100, Color.RED, Color.BLUE))
                .stream().map(Picture::hundredths).toList());
    }

    @Test
    void fitsAndNeverEnlarges() {
        assertEquals(new Gif.Size(853, 480), Gif.Size.of(1920, 1080));
        assertEquals(new Gif.Size(854, 366), Gif.Size.of(1920, 822));
        assertEquals(new Gif.Size(360, 480), Gif.Size.of(810, 1080));
        assertEquals(new Gif.Size(640, 360), Gif.Size.of(640, 360));
        assertEquals(new Gif.Size(854, 1), Gif.Size.of(1920, 2));
    }

    @Test
    void aPaletteKeepsAFewColoursExactlyAndComesCloseToMany() {
        int[] few = IntStream.range(0, 10_000).map(i -> (i % 200) * 0x010203 & 0xFFFFFF).toArray();
        assertTrue(meanError(few) < 3, "few: " + meanError(few));

        Random random = new Random(7);
        int[] many = IntStream.range(0, 100_000).map(i -> {
            int light = i / 400;
            return light + random.nextInt(6) << 16 | light / 2 + random.nextInt(40) << 8
                    | 128 + random.nextInt(100);
        }).toArray();
        assertTrue(meanError(many) < 8, "many: " + meanError(many));
        assertEquals(0, meanError(new int[] {0x123456, 0x123456}));
        assertEquals(0, meanError(new int[] {0xFFFFFF, 0, 0xFFFFFF}));
    }

    private static double meanError(int[] rgb) {
        Palette palette = new Palette(rgb);
        long error = 0;
        for (int colour : rgb) {
            int given = palette.colours().getRGB(palette.nearest(colour) & 0xFF);
            for (int shift = 0; shift <= 16; shift += 8) {
                error += Math.abs((colour >> shift & 0xFF) - (given >> shift & 0xFF));
            }
        }
        return error / (3.0 * rgb.length);
    }

    private static void assertClose(Color expected, int rgb, int most) {
        Color actual = new Color(rgb);
        assertTrue(Math.abs(expected.getRed() - actual.getRed()) <= most
                && Math.abs(expected.getGreen() - actual.getGreen()) <= most
                && Math.abs(expected.getBlue() - actual.getBlue()) <= most,
                expected + " but was " + actual);
    }

    private List<Picture> gif(int width, int height, long millis, List<RecordedFrame> film)
            throws IOException {
        Path file = Files.write(temp.resolve("video.gif"), new byte[1_000_000]);
        Gif.write(file, Gif.Size.of(width, height), millis, new Film(film));
        return read(file);
    }

    private static List<Picture> read(Path file) throws IOException {
        ImageReader reader = ImageIO.getImageReadersByFormatName("gif").next();
        try (ImageInputStream input = ImageIO.createImageInputStream(file.toFile())) {
            reader.setInput(input);
            List<Picture> pictures = new ArrayList<>();
            for (int i = 0; i < reader.getNumImages(true); i++) {
                IIOMetadataNode about = (IIOMetadataNode) reader.getImageMetadata(i)
                        .getAsTree("javax_imageio_gif_image_1.0");
                IIOMetadataNode control = (IIOMetadataNode)
                        about.getElementsByTagName("GraphicControlExtension").item(0);
                pictures.add(new Picture(reader.read(i),
                        Integer.parseInt(control.getAttribute("delayTime")),
                        about.getElementsByTagName("ApplicationExtension").getLength() == 1));
            }
            return pictures;
        } finally {
            reader.dispose();
        }
    }
}
