package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.imageio.ImageIO;

final class Judge {

    static final int MATCHED = 0;
    static final int MISMATCHED = 1;
    static final int UNUSABLE = 2;

    static final Pattern FILE_NAME = Pattern.compile("(\\d{2})-([ab])\\.png");

    record Verdict(int exitCode, List<String> messages, Map<String, Object> report) {
    }

    private final Spec spec;

    Judge(Spec spec) {
        this.spec = spec;
    }

    List<String> mismatches(BufferedImage image, String set) {
        return mismatches(image, set, spec.integer("guiMarker", "judge", "channelTolerance"));
    }

    List<String> mismatches(BufferedImage image, String set, int guiTolerance) {
        List<String> mismatches = new ArrayList<>();
        int width = spec.integer("image", "width");
        int height = spec.integer("image", "height");
        if (image.getWidth() != width || image.getHeight() != height) {
            mismatches.add("size " + image.getWidth() + "x" + image.getHeight()
                    + ", expected " + width + "x" + height);
            return mismatches;
        }
        gui(image, set, guiTolerance, mismatches);
        world(image, set, mismatches);
        return mismatches;
    }

    List<String> worldMismatches(BufferedImage image, String set) {
        List<String> mismatches = new ArrayList<>();
        if (image.getWidth() != spec.integer("image", "width")
                || image.getHeight() != spec.integer("image", "height")) {
            mismatches.add("size " + image.getWidth() + "x" + image.getHeight());
            return mismatches;
        }
        world(image, set, mismatches);
        return mismatches;
    }

    private void gui(BufferedImage image, String set, int tolerance, List<String> mismatches) {
        Spec.Rect region = spec.rect("guiMarker", "judge", "region");
        double required = spec.decimal("guiMarker", "judge", "minimumMatchingShare");
        int[] expected = spec.rgb("guiMarker", "glyphs", set, "rgb");

        int matching = 0;
        String firstMiss = null;
        for (int y = region.y(); y < region.y() + region.height(); y++) {
            for (int x = region.x(); x < region.x() + region.width(); x++) {
                int argb = image.getRGB(x, y);
                if (argb >>> 24 == 255
                        && Math.abs((argb >> 16 & 255) - expected[0]) <= tolerance
                        && Math.abs((argb >> 8 & 255) - expected[1]) <= tolerance
                        && Math.abs((argb & 255) - expected[2]) <= tolerance) {
                    matching++;
                } else if (firstMiss == null) {
                    firstMiss = String.format("first miss at %d,%d is rgb(%d,%d,%d) alpha %d",
                            x, y, argb >> 16 & 255, argb >> 8 & 255, argb & 255, argb >>> 24);
                }
            }
        }
        double share = (double) matching / (region.width() * region.height());
        if (share < required) {
            mismatches.add(String.format("gui region %d,%d %dx%d: %.1f%% match rgb%s, need %.0f%%; %s",
                    region.x(), region.y(), region.width(), region.height(), share * 100,
                    Arrays.toString(expected), required * 100, firstMiss));
        }
    }

    private void world(BufferedImage image, String set, List<String> mismatches) {
        int patch = spec.integer("worldMarker", "judge", "patch");
        double tolerance = spec.decimal("worldMarker", "judge", "hueToleranceDegrees");
        double minimumSaturation = spec.decimal("worldMarker", "judge", "minimumSaturation");
        double minimumValue = spec.decimal("worldMarker", "judge", "minimumValue");

        for (Spec.Sample sample : spec.samples()) {
            String color = sample.color(set);
            double expectedHue = spec.decimal("worldMarker", "paletteHue", color);
            int[][] channels = new int[4][patch * patch];
            int index = 0;
            for (int dy = -patch / 2; dy <= patch / 2; dy++) {
                for (int dx = -patch / 2; dx <= patch / 2; dx++) {
                    int argb = image.getRGB(sample.x() + dx, sample.y() + dy);
                    for (int channel = 0; channel < 4; channel++) {
                        channels[channel][index] = argb >>> (24 - channel * 8) & 255;
                    }
                    index++;
                }
            }
            for (int[] channel : channels) {
                Arrays.sort(channel);
            }
            int alpha = channels[0][index / 2];
            int red = channels[1][index / 2];
            int green = channels[2][index / 2];
            int blue = channels[3][index / 2];
            float[] hsv = java.awt.Color.RGBtoHSB(red, green, blue, null);
            double hue = hsv[0] * 360.0;
            double distance = Math.abs(hue - expectedHue) % 360;
            distance = Math.min(distance, 360 - distance);
            if (alpha != 255 || distance > tolerance || hsv[1] < minimumSaturation || hsv[2] < minimumValue) {
                mismatches.add(String.format(
                        "world sample %d,%d: expected %s hue %.1f, got rgb(%d,%d,%d) alpha %d"
                                + " hue %.1f saturation %.2f value %.2f",
                        sample.x(), sample.y(), color, expectedHue, red, green, blue, alpha,
                        hue, hsv[1], hsv[2]));
            }
        }
    }

    Verdict judge(Path directory) {
        List<Path> files;
        List<String> ignored = new ArrayList<>();
        try (Stream<Path> listed = Files.list(directory)) {
            files = listed.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".png"))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return unusable("cannot list " + directory + ": " + e);
        }

        List<String> messages = new ArrayList<>();
        List<Object> images = new ArrayList<>();
        int exitCode = MATCHED;
        for (Path file : files) {
            String name = file.getFileName().toString();
            Matcher matcher = FILE_NAME.matcher(name);
            if (!matcher.matches()) {
                ignored.add(name);
                continue;
            }
            BufferedImage image;
            try {
                image = ImageIO.read(file.toFile());
            } catch (IOException | RuntimeException e) {
                image = null;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("file", name);
            images.add(entry);
            if (image == null) {
                exitCode = UNUSABLE;
                entry.put("unreadable", true);
                messages.add(name + ": unreadable image");
                continue;
            }
            String set = matcher.group(2);
            List<String> mismatches = mismatches(image, set);
            entry.put("set", set);
            entry.put("matched", mismatches.isEmpty());
            entry.put("mismatches", mismatches);
            if (!mismatches.isEmpty()) {
                exitCode = Math.max(exitCode, MISMATCHED);
                String other = "a".equals(set) ? "b" : "a";
                boolean stale = mismatches(image, other).isEmpty();
                entry.put("showsOtherSet", stale);
                messages.add(name + ": " + mismatches.size() + " mismatch(es)"
                        + (stale ? ", the screen shows set " + other : ""));
                mismatches.forEach(mismatch -> messages.add("  " + mismatch));
            }
        }
        if (images.isEmpty()) {
            exitCode = UNUSABLE;
            messages.add("no image named <two digits>-<a|b>.png in " + directory);
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("exitCode", exitCode);
        report.put("images", images);
        report.put("ignored", ignored);
        return new Verdict(exitCode, messages, report);
    }

    private static Verdict unusable(String message) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("exitCode", UNUSABLE);
        report.put("error", message);
        return new Verdict(UNUSABLE, List.of(message), report);
    }
}
