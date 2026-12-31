package moe.vitamin.minecraft.mcp.client.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FilmTest {

    private static final FrameSize SIZE = new FrameSize(64, 32);

    @TempDir
    private Path folder;

    @Test
    void keepsEveryPictureInOrderWithItsTimeAndColours() throws Exception {
        Film film = Film.of(SIZE, 3, folder);
        int[] shades = new int[40];
        for (int i = 0; i < shades.length; i++) {
            shades[i] = i * 6;
            expose(film, i * 33, 255 - shades[i], shades[i], 40);
        }
        film.develop().get(20, TimeUnit.SECONDS);

        assertEquals(shades.length, film.frames());
        assertNull(film.failure());
        List<RecordedFrame> frames = frames(film);
        assertEquals(shades.length, frames.size());
        for (int i = 0; i < shades.length; i++) {
            assertEquals(i * 33, frames.get(i).millis());
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(frames.get(i).jpeg()));
            assertEquals(SIZE, new FrameSize(image.getWidth(), image.getHeight()));
            assertColour(255 - shades[i], shades[i], 40, image.getRGB(20, 10));
        }
        assertEquals(frames.size(), frames(film).size());
        film.discard();
    }

    @Test
    void theFirstRowIsTheTopOfThePicture() throws Exception {
        Film film = Film.of(SIZE, 1, folder);
        ByteBuffer blank = film.nextBlank();
        for (int y = 0; y < SIZE.height(); y++) {
            for (int x = 0; x < SIZE.width(); x++) {
                put(blank, y < 16 ? 250 : 5, 5, x < 32 ? 5 : 250);
            }
        }
        film.expose(blank.flip(), 0);
        film.develop().get(20, TimeUnit.SECONDS);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(frames(film).getFirst().jpeg()));
        assertColour(250, 5, 5, image.getRGB(8, 4));
        assertColour(250, 5, 250, image.getRGB(56, 4));
        assertColour(5, 5, 5, image.getRGB(8, 28));
        assertColour(5, 5, 250, image.getRGB(56, 28));
        film.discard();
    }

    @Test
    void hasNoMoreBlanksThanItCanPress() throws Exception {
        Film film = Film.of(SIZE, 1, folder);
        List<ByteBuffer> taken = new ArrayList<>();
        for (ByteBuffer blank = film.blank(); blank != null; blank = film.blank()) {
            taken.add(blank);
        }
        assertEquals(3, taken.size());
        film.expose(filled(taken.getFirst(), 1, 2, 3), 0);
        assertNotNull(film.nextBlank());
        film.develop().get(20, TimeUnit.SECONDS);
        assertEquals(1, film.frames());
        film.discard();
    }

    @Test
    void leavesNoFileBehind() throws Exception {
        Film film = Film.of(SIZE, 1, folder);
        expose(film, 0, 1, 2, 3);
        film.develop().get(20, TimeUnit.SECONDS);
        film.discard();
        try (Stream<Path> files = Files.list(folder)) {
            assertEquals(List.of(), files.toList());
        }
        assertThrows(IOException.class, () -> film.copyTo(new ByteArrayOutputStream()));
    }

    @Test
    void remembersThatAPictureCouldNotBeStored() throws Exception {
        Film film = Film.of(SIZE, 1, folder);
        film.discard();
        expose(film, 0, 1, 2, 3);
        film.develop().get(20, TimeUnit.SECONDS);
        assertNotNull(film.failure());
        assertEquals(0, film.frames());
    }

    private static void expose(Film film, int millis, int red, int green, int blue) {
        film.expose(filled(film.nextBlank(), red, green, blue), millis);
    }

    private static ByteBuffer filled(ByteBuffer blank, int red, int green, int blue) {
        while (blank.hasRemaining()) {
            put(blank, red, green, blue);
        }
        return blank.flip();
    }

    private static void put(ByteBuffer pixels, int red, int green, int blue) {
        pixels.put((byte) red).put((byte) green).put((byte) blue).put((byte) 255);
    }

    private static void assertColour(int red, int green, int blue, int rgb) {
        int[] wanted = {red, green, blue};
        int[] found = {rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255};
        for (int i = 0; i < wanted.length; i++) {
            assertEquals(wanted[i], found[i], 6, "channel " + i + " of " + Integer.toHexString(rgb));
        }
    }

    private static List<RecordedFrame> frames(Film film) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        film.copyTo(bytes);
        assertEquals(film.bytes(), bytes.size());
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        List<RecordedFrame> frames = new ArrayList<>();
        for (RecordedFrame frame = RecordedFrame.read(in); frame != null; frame = RecordedFrame.read(in)) {
            frames.add(frame);
        }
        return frames;
    }
}
