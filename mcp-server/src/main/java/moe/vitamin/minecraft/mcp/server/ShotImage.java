package moe.vitamin.minecraft.mcp.server;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;

final class ShotImage {

    static final int MAX_SIDE = 1280;

    private static final long MAX_PIXELS = 64L * 1024 * 1024;

    private ShotImage() {
    }

    record Region(int x, int y, int width, int height) {
    }

    record Shown(byte[] png, int width, int height, Region region, double scale,
            int unnumbered) {
    }

    static void headless() {
        System.setProperty("java.awt.headless", "true");
    }

    static BufferedImage decode(byte[] png) {
        return decode(png, "png");
    }

    static BufferedImage decode(byte[] image, String format) {
        try (ImageInputStream input =
                new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new IllegalStateException("internal: the client sent no readable image");
            }
            ImageReader reader = readers.next();
            try {
                if (!format.equalsIgnoreCase(reader.getFormatName())) {
                    throw new IllegalStateException("internal: the client's image is not a "
                            + format.toUpperCase(Locale.ROOT));
                }
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > MAX_PIXELS) {
                    throw new IllegalStateException(
                            "image_too_large: the client's image has too many pixels");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException e) {
            throw new IllegalStateException(
                    "internal: the client's " + format.toUpperCase(Locale.ROOT)
                            + " could not be read: " + e.getMessage(), e);
        }
    }

    static Shown shown(
            byte[] png, BufferedImage original, Region requested, List<SlotArea> slots) {
        Region region = requested == null
                ? new Region(0, 0, original.getWidth(), original.getHeight())
                : requested;
        if (region.x() < 0 || region.y() < 0 || region.width() < 1 || region.height() < 1
                || (long) region.x() + region.width() > original.getWidth()
                || (long) region.y() + region.height() > original.getHeight()) {
            throw new IllegalArgumentException("bad_request: 'region' " + region + " is outside "
                    + "the " + original.getWidth() + "x" + original.getHeight() + " screenshot. "
                    + "Use pixels of the original, not of the shrunken image.");
        }
        int longest = Math.max(region.width(), region.height());
        boolean whole = region.width() == original.getWidth()
                && region.height() == original.getHeight();
        if (whole && longest <= MAX_SIDE && slots.isEmpty()) {
            return new Shown(png, region.width(), region.height(), region, 1.0, 0);
        }
        double scale = Math.min(1.0, (double) MAX_SIDE / longest);
        int width = Math.max(1, (int) Math.round(region.width() * scale));
        int height = Math.max(1, (int) Math.round(region.height() * scale));
        BufferedImage image = resize(
                original.getSubimage(region.x(), region.y(), region.width(), region.height()),
                width, height);
        int unnumbered = SlotNumbers.draw(image, region, slots);
        return new Shown(encode(image), width, height, region, scale, unnumbered);
    }

    static BufferedImage resize(BufferedImage source, int width, int height) {
        BufferedImage current = source;
        while (current.getWidth() / 2 >= width && current.getHeight() / 2 >= height) {
            current = draw(current, current.getWidth() / 2, current.getHeight() / 2);
        }
        return draw(current, width, height);
    }

    private static BufferedImage draw(BufferedImage source, int width, int height) {
        BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private static byte[] encode(BufferedImage image) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream output = new MemoryCacheImageOutputStream(bytes)) {
            ImageIO.write(image, "png", output);
        } catch (IOException e) {
            throw new IllegalStateException("internal: could not encode the image", e);
        }
        return bytes.toByteArray();
    }
}
