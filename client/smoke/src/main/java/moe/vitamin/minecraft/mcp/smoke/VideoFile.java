package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageInputStream;

record VideoFile(int pictures, long millis, List<BufferedImage> samples) {

    static final String MP4 = "mp4";
    static final String GIF = "gif";

    private static final int A_SECOND = 30;
    private static final int EVERY = 5;
    private static final int CHANNELS = 3;
    private static final String GIF_PICTURE = "javax_imageio_gif_image_1.0";

    interface Player {
        VideoFile play(Path file, String format, int width, int height);
    }

    static Player player(Path ffmpeg) {
        return (file, format, width, height) -> {
            try {
                return switch (format) {
                    case MP4 -> mp4(ffmpeg, file, width, height);
                    case GIF -> gif(file);
                    default -> throw new SmokeException("nobody can play a " + format);
                };
            } catch (IOException e) {
                throw new SmokeException("cannot play " + file + ": " + e);
            }
        };
    }

    private static VideoFile mp4(Path ffmpeg, Path file, int width, int height) throws IOException {
        if (ffmpeg == null) {
            throw new SmokeException("this run has no ffmpeg to play " + file);
        }
        Process process = new ProcessBuilder(ffmpeg.toString(), "-nostdin", "-hide_banner", "-loglevel", "error",
                "-i", file.toString(), "-vf", "scale=in_color_matrix=bt709:in_range=tv:out_range=pc,format=rgb24",
                "-f", "rawvideo", "-pix_fmt", "rgb24", "pipe:1")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        List<BufferedImage> samples = new ArrayList<>();
        int pictures = 0;
        try (InputStream in = new BufferedInputStream(process.getInputStream(), 1 << 20)) {
            byte[] last = null;
            byte[] rgb = in.readNBytes(width * height * CHANNELS);
            while (rgb.length > 0) {
                if (rgb.length < width * height * CHANNELS) {
                    throw new SmokeException(file + " does not have pictures of " + width + "x" + height);
                }
                if (pictures % EVERY == 0) {
                    samples.add(image(rgb, width, height));
                }
                pictures++;
                last = rgb;
                rgb = in.readNBytes(width * height * CHANNELS);
            }
            if (last != null) {
                samples.add(image(last, width, height));
            }
            if (process.waitFor() != 0) {
                throw new SmokeException("ffmpeg cannot play " + file);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted while playing " + file);
        } finally {
            process.destroyForcibly();
        }
        return new VideoFile(pictures, Math.round(pictures * 1_000.0 / A_SECOND), samples);
    }

    private static BufferedImage image(byte[] rgb, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0, at = 0; y < height; y++) {
            for (int x = 0; x < width; x++, at += CHANNELS) {
                image.setRGB(x, y, (rgb[at] & 255) << 16 | (rgb[at + 1] & 255) << 8 | rgb[at + 2] & 255);
            }
        }
        return image;
    }

    private static VideoFile gif(Path file) throws IOException {
        ImageReader reader = ImageIO.getImageReadersByFormatName(GIF).next();
        try (ImageInputStream in = ImageIO.createImageInputStream(file.toFile())) {
            if (in == null) {
                throw new IOException("it cannot be opened");
            }
            reader.setInput(in);
            int pictures = reader.getNumImages(true);
            List<BufferedImage> samples = new ArrayList<>();
            long hundredths = 0;
            for (int i = 0; i < pictures; i++) {
                samples.add(reader.read(i));
                IIOMetadataNode control = (IIOMetadataNode) ((IIOMetadataNode) reader.getImageMetadata(i)
                        .getAsTree(GIF_PICTURE)).getElementsByTagName("GraphicControlExtension").item(0);
                hundredths += Integer.parseInt(control.getAttribute("delayTime"));
            }
            return new VideoFile(pictures, hundredths * 10, samples);
        } finally {
            reader.dispose();
        }
    }
}
