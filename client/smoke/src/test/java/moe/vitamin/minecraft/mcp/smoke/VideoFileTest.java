package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VideoFileTest {

    private static final String GIF_PICTURE = "javax_imageio_gif_image_1.0";
    private static final List<Color> COLOURS = List.of(Color.RED, Color.GREEN, Color.BLUE);

    @TempDir
    Path folder;

    @Test
    void playsEveryPictureOfAGifForItsTime() throws IOException {
        Path file = folder.resolve("made.gif");
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (ImageOutputStream out = ImageIO.createImageOutputStream(file.toFile())) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            for (int i = 0; i < COLOURS.size(); i++) {
                BufferedImage image = Screens.solid(COLOURS.get(i), 32, 16);
                IIOMetadata about = writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), null);
                IIOMetadataNode root = (IIOMetadataNode) about.getAsTree(GIF_PICTURE);
                IIOMetadataNode control =
                        (IIOMetadataNode) root.getElementsByTagName("GraphicControlExtension").item(0);
                control.setAttribute("delayTime", String.valueOf(10 * (i + 1)));
                about.setFromTree(GIF_PICTURE, root);
                writer.writeToSequence(new IIOImage(image, null, about), null);
            }
            writer.endWriteSequence();
        }
        VideoFile video = VideoFile.player(null).play(file, VideoFile.GIF, 32, 16);
        assertEquals(3, video.pictures());
        assertEquals(600, video.millis());
        for (int i = 0; i < COLOURS.size(); i++) {
            assertEquals(COLOURS.get(i).getRGB(), video.samples().get(i).getRGB(9, 9));
        }
    }

    @Test
    void playsAnMp4WhereThereIsFfmpeg() throws Exception {
        Path ffmpeg = Stream.of(System.getenv("PATH").split(File.pathSeparator))
                .flatMap(folder -> Stream.of("ffmpeg", "ffmpeg.exe").map(name -> new File(folder, name)))
                .filter(File::isFile).map(File::toPath).findFirst().orElse(null);
        assumeTrue(ffmpeg != null);
        Path file = folder.resolve("made.mp4");
        Process made = new ProcessBuilder(ffmpeg.toString(), "-nostdin", "-hide_banner", "-loglevel", "error",
                "-f", "lavfi", "-i", "color=c=0x2050E0:size=64x32:rate=30:duration=2",
                "-vf", "scale=out_color_matrix=bt709:out_range=tv,format=yuv420p", "-colorspace", "bt709",
                file.toString()).redirectErrorStream(true).redirectOutput(folder.resolve("said.txt").toFile()).start();
        assertTrue(made.waitFor(30, TimeUnit.SECONDS));
        assumeTrue(made.exitValue() == 0, Files.readString(folder.resolve("said.txt")));

        VideoFile video = VideoFile.player(ffmpeg).play(file, VideoFile.MP4, 64, 32);
        assertEquals(60, video.pictures());
        assertEquals(2_000, video.millis());
        assertEquals(13, video.samples().size());
        Color shown = new Color(video.samples().getLast().getRGB(20, 20));
        assertEquals(0x20, shown.getRed(), 8);
        assertEquals(0x50, shown.getGreen(), 8);
        assertEquals(0xE0, shown.getBlue(), 8);
        assertThrows(SmokeException.class, () -> VideoFile.player(ffmpeg).play(file, VideoFile.MP4, 50, 50));
    }

    @Test
    void saysWhenItCannotPlayAVideo() {
        assertThrows(SmokeException.class,
                () -> VideoFile.player(null).play(folder.resolve("made.mp4"), VideoFile.MP4, 2, 2));
        assertThrows(SmokeException.class,
                () -> VideoFile.player(null).play(folder.resolve("made.avi"), "avi", 2, 2));
        assertThrows(SmokeException.class,
                () -> VideoFile.player(null).play(folder.resolve("none.gif"), VideoFile.GIF, 2, 2));
    }
}
