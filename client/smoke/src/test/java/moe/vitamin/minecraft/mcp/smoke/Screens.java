package moe.vitamin.minecraft.mcp.smoke;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;

final class Screens {

    static final int[][] RED_GREEN_BLUE_YELLOW = {{224, 48, 48}, {48, 192, 72}, {56, 88, 224}, {224, 200, 48}};

    private Screens() {
    }

    private static final Map<String, BufferedImage> NORMAL = new ConcurrentHashMap<>();
    private static final Map<BufferedImage, byte[]> PNG = Collections.synchronizedMap(new WeakHashMap<>());

    private static Spec spec;
    private static BufferedImage title;

    static synchronized Spec spec() {
        if (spec != null) {
            return spec;
        }
        try {
            spec = Spec.load(Path.of(System.getProperty("smoke.spec")));
            return spec;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    static BufferedImage normal(String set) {
        return NORMAL.computeIfAbsent(set, wanted -> screen(wanted, wanted, 70.0));
    }

    static BufferedImage screen(String guiSet, String worldSet, double verticalFov) {
        Spec spec = spec();
        BufferedImage image = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_ARGB);
        double pixelsPerBlock = 360.0 / Math.tan(Math.toRadians(verticalFov / 2)) / 4.0;
        List<String> quadrants = spec.texts("worldMarker", "quadrants", worldSet);
        for (int y = 0; y < 720; y++) {
            for (int x = 0; x < 1280; x++) {
                double worldX = (640 - (x + 0.5)) / pixelsPerBlock;
                double worldY = 200 + (360 - (y + 0.5)) / pixelsPerBlock;
                int rgb = 0xFF87B5F5;
                if (worldX >= -7 && worldX < 7 && worldY >= 196 && worldY < 204) {
                    double u = Math.ceil(worldX) - worldX;
                    double v = Math.ceil(worldY) - worldY;
                    int quadrant = (v < 0.5 ? 0 : 2) + (u < 0.5 ? 0 : 1);
                    rgb = argb(spec.rgb("worldMarker", "palette", quadrants.get(quadrant)));
                }
                image.setRGB(x, y, rgb);
            }
        }
        Spec.Rect glyph = spec.rect("guiMarker", "glyphOnScreen");
        fill(image, glyph, new Color(argb(spec.rgb("guiMarker", "glyphs", guiSet, "rgb"))));
        return image;
    }

    static BufferedImage solid(Color color, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        fill(image, new Spec.Rect(0, 0, width, height), color);
        return image;
    }

    static synchronized BufferedImage titleScreen() {
        if (title == null) {
            title = drawTitleScreen();
        }
        return title;
    }

    private static BufferedImage drawTitleScreen() {
        BufferedImage image = new BufferedImage(1280, 720, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = image.createGraphics();
        for (int x = 0; x < 1280; x += 8) {
            graphics.setColor(Color.getHSBColor(x / 1280f, 0.4f, 0.6f));
            graphics.fillRect(x, 0, 8, 720);
        }
        graphics.setColor(new Color(111, 111, 111));
        for (int row = 0; row < 4; row++) {
            graphics.fillRect(440, 300 + row * 48, 400, 40);
        }
        graphics.dispose();
        return image;
    }

    static BufferedImage noisy(BufferedImage source, long seed) {
        Random random = new Random(seed);
        BufferedImage image = copy(source);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int argb = image.getRGB(x, y);
                int result = argb & 0xFF000000;
                for (int shift = 0; shift < 24; shift += 8) {
                    int channel = (argb >> shift & 255) + random.nextInt(5) - 2;
                    if (random.nextInt(200) == 0) {
                        channel = random.nextInt(256);
                    }
                    result |= Math.max(0, Math.min(255, channel)) << shift;
                }
                image.setRGB(x, y, result);
            }
        }
        return image;
    }

    static BufferedImage hueRotated(BufferedImage source, double degrees, Spec.Rect keep) {
        BufferedImage image = copy(source);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (x >= keep.x() && x < keep.x() + keep.width() && y >= keep.y() && y < keep.y() + keep.height()) {
                    continue;
                }
                int rgb = image.getRGB(x, y);
                float[] hsv = Color.RGBtoHSB(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, null);
                image.setRGB(x, y, Color.HSBtoRGB((float) (hsv[0] + degrees / 360), hsv[1], hsv[2]));
            }
        }
        return image;
    }

    static BufferedImage copy(BufferedImage source) {
        BufferedImage image = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, source.getWidth(), source.getHeight(),
                source.getRGB(0, 0, source.getWidth(), source.getHeight(), null, 0, source.getWidth()),
                0, source.getWidth());
        return image;
    }

    static void fill(BufferedImage image, Spec.Rect rect, Color color) {
        for (int y = rect.y(); y < rect.y() + rect.height(); y++) {
            for (int x = rect.x(); x < rect.x() + rect.width(); x++) {
                image.setRGB(x, y, color.getRGB());
            }
        }
    }

    static byte[] png(BufferedImage image) {
        return PNG.computeIfAbsent(image, drawn -> {
            try {
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ImageIO.write(drawn, "png", bytes);
                return bytes.toByteArray();
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    static byte[] jpeg(BufferedImage image) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            if (!ImageIO.write(image, "jpeg", bytes)) {
                throw new AssertionError("this picture cannot be a JPEG");
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return bytes.toByteArray();
    }

    static void save(BufferedImage image, Path file) {
        try {
            Files.write(file, png(image));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static int argb(int[] rgb) {
        return 0xFF000000 | rgb[0] << 16 | rgb[1] << 8 | rgb[2];
    }
}
