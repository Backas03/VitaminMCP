package moe.vitamin.minecraft.mcp.server;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class Gif {

    static final int PICTURES_PER_SECOND = 10;

    private static final int MAX_WIDTH = 854;
    private static final int MAX_HEIGHT = 480;
    private static final int HUNDREDTHS = 100 / PICTURES_PER_SECOND;
    private static final int LEAST_HUNDREDTHS = 2;
    private static final int MOST_THREADS = 4;
    private static final byte[] FOREVER = {1, 0, 0};
    private static final String METADATA = "javax_imageio_gif_image_1.0";

    private Gif() {
    }

    record Size(int width, int height) {

        static Size of(int width, int height) {
            double scale = Math.min(1.0,
                    Math.min((double) MAX_WIDTH / width, (double) MAX_HEIGHT / height));
            return new Size(Math.max(1, (int) Math.round(width * scale)),
                    Math.max(1, (int) Math.round(height * scale)));
        }
    }

    private record Picture(Future<BufferedImage> drawn, int hundredths) {
    }

    static void write(Path file, Size size, long millis, ClientLink.Frames frames)
            throws IOException {
        int threads = Math.min(MOST_THREADS, Runtime.getRuntime().availableProcessors());
        ExecutorService drawing = Executors.newFixedThreadPool(threads, task -> {
            Thread thread = new Thread(task, "VitaminMCP-gif");
            thread.setDaemon(true);
            return thread;
        });
        ImageWriter writer = ImageIO.getImageWritersByFormatName("gif").next();
        try (OutputStream bytes = new BufferedOutputStream(Files.newOutputStream(file));
                ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.prepareWriteSequence(null);
            Timeline timeline = new Timeline(frames, PICTURES_PER_SECOND, millis);
            int end = Math.max(HUNDREDTHS, (int) Math.round(millis / 10.0));
            Deque<Picture> pending = new ArrayDeque<>();
            boolean first = true;
            byte[] shown = timeline.next();
            for (int from = 0, tick = 1; shown != null; tick++) {
                byte[] next = timeline.next();
                if (next != null && Arrays.equals(shown, next)) {
                    continue;
                }
                byte[] jpeg = shown;
                pending.add(new Picture(drawing.submit(() -> drawn(jpeg, size)), Math.max(
                        LEAST_HUNDREDTHS, (next == null ? end : tick * HUNDREDTHS) - from)));
                from = tick * HUNDREDTHS;
                shown = next;
                while (pending.size() > (next == null ? 0 : 2 * threads)) {
                    write(writer, pending.remove(), first);
                    out.flushBefore(out.getStreamPosition());
                    first = false;
                }
            }
            writer.endWriteSequence();
        } finally {
            drawing.shutdownNow();
            writer.dispose();
        }
    }

    private static BufferedImage drawn(byte[] jpeg, Size size) {
        BufferedImage small =
                ShotImage.resize(ShotImage.decode(jpeg, "jpeg"), size.width(), size.height());
        int[] rgb = ((DataBufferInt) small.getRaster().getDataBuffer()).getData();
        Palette palette = new Palette(rgb);
        BufferedImage indexed = new BufferedImage(size.width(), size.height(),
                BufferedImage.TYPE_BYTE_INDEXED, palette.colours());
        byte[] colours = ((DataBufferByte) indexed.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < colours.length; i++) {
            colours[i] = palette.nearest(rgb[i]);
        }
        return indexed;
    }

    private static void write(ImageWriter writer, Picture picture, boolean first)
            throws IOException {
        BufferedImage image = finished(picture.drawn());
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setProgressiveMode(ImageWriteParam.MODE_DISABLED);
        IIOMetadata about =
                writer.getDefaultImageMetadata(new ImageTypeSpecifier(image), param);
        IIOMetadataNode root = new IIOMetadataNode(METADATA);
        IIOMetadataNode control = new IIOMetadataNode("GraphicControlExtension");
        control.setAttribute("disposalMethod", "doNotDispose");
        control.setAttribute("userInputFlag", "FALSE");
        control.setAttribute("transparentColorFlag", "FALSE");
        control.setAttribute("transparentColorIndex", "0");
        control.setAttribute("delayTime", String.valueOf(picture.hundredths()));
        root.appendChild(control);
        if (first) {
            IIOMetadataNode loop = new IIOMetadataNode("ApplicationExtension");
            loop.setAttribute("applicationID", "NETSCAPE");
            loop.setAttribute("authenticationCode", "2.0");
            loop.setUserObject(FOREVER);
            IIOMetadataNode extensions = new IIOMetadataNode("ApplicationExtensions");
            extensions.appendChild(loop);
            root.appendChild(extensions);
        }
        about.mergeTree(METADATA, root);
        writer.writeToSequence(new IIOImage(image, null, about), param);
    }

    private static BufferedImage finished(Future<BufferedImage> drawn) {
        try {
            return drawn.get();
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(e.getCause().getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while making the video", e);
        }
    }
}
