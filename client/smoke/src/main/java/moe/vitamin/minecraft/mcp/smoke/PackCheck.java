package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.imageio.ImageIO;

final class PackCheck {

    private final Spec spec;
    private final Map<String, byte[]> entries = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();

    private PackCheck(Spec spec) {
        this.spec = spec;
    }

    static List<String> problems(Spec spec, byte[] zip) throws IOException {
        PackCheck check = new PackCheck(spec);
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                check.entries.put(entry.getName(), in.readAllBytes());
            }
        }
        check.font();
        check.glyphs();
        check.blocks();
        check.metadata();
        return check.problems;
    }

    private void font() {
        Object font = json(spec.text("guiMarker", "fontFile"));
        if (font == null) {
            return;
        }
        List<Object> providers = Json.array(Json.at(font, "providers"));
        if (providers.size() != 1 || !providers.get(0).equals(spec.get("guiMarker", "provider"))) {
            problems.add("font provider differs from the spec: " + Json.write(providers));
        }
    }

    private void glyphs() throws IOException {
        String file = spec.text("guiMarker", "texture", "file");
        BufferedImage image = image(file, spec.integer("guiMarker", "texture", "width"),
                spec.integer("guiMarker", "texture", "height"));
        if (image == null) {
            return;
        }
        int half = image.getWidth() / 2;
        flat(file, image, 0, 0, half, image.getHeight(), spec.rgb("guiMarker", "glyphs", "a", "rgb"));
        flat(file, image, half, 0, half, image.getHeight(), spec.rgb("guiMarker", "glyphs", "b", "rgb"));
    }

    private void blocks() throws IOException {
        for (String set : spec.texts("colorSets")) {
            String file = spec.text("worldMarker", "textures", set);
            BufferedImage image = image(file, spec.integer("worldMarker", "texture", "width"),
                    spec.integer("worldMarker", "texture", "height"));
            if (image != null) {
                int w = image.getWidth() / 2;
                int h = image.getHeight() / 2;
                List<String> quadrants = spec.texts("worldMarker", "quadrants", set);
                for (int i = 0; i < 4; i++) {
                    flat(file, image, i % 2 * w, i / 2 * h, w, h,
                            spec.rgb("worldMarker", "palette", quadrants.get(i)));
                }
            }
            String modelFile = spec.text("worldMarker", "models", set);
            Object model = json(modelFile);
            if (model == null) {
                continue;
            }
            if (!Boolean.FALSE.equals(Json.object(model).get("ambientocclusion"))) {
                problems.add(modelFile + " must turn ambientocclusion off");
            }
            if (!Pack.resourceId(file).equals(Json.at(model, "textures", "marker"))) {
                problems.add(modelFile + " does not use " + file);
            }
            Map<String, Object> element = Json.object(Json.array(Json.at(model, "elements")).get(0));
            if (!Boolean.FALSE.equals(element.get("shade"))) {
                problems.add(modelFile + " must turn shade off");
            }
            Map<String, Object> faces = Json.object(element.get("faces"));
            if (faces.size() != 6 || faces.values().stream().anyMatch(face ->
                    !"#marker".equals(Json.object(face).get("texture")) || Json.object(face).containsKey("uv"))) {
                problems.add(modelFile + " must put the marker on six faces with default UV");
            }
        }
    }

    private void metadata() {
        Object meta = json("pack.mcmeta");
        if (meta == null) {
            return;
        }
        Map<String, Object> pack = Json.object(Json.at(meta, "pack"));
        long min = (Long) pack.get("min_format");
        long max = (Long) pack.get("max_format");
        if (min <= Pack.LAST_PRE_MINOR_FORMAT) {
            Object format = pack.get("pack_format");
            if (!(format instanceof Long value) || value < min || value > max) {
                problems.add("pack.mcmeta needs a pack_format inside " + min + ".." + max);
            }
            if (!List.of(min, max).equals(pack.get("supported_formats"))) {
                problems.add("pack.mcmeta supported_formats must be [" + min + "," + max + "]");
            }
        } else if (pack.containsKey("supported_formats")) {
            problems.add("pack.mcmeta must not carry supported_formats above format 64");
        }
    }

    private Object json(String name) {
        byte[] bytes = entries.get(name);
        if (bytes == null) {
            problems.add("missing " + name);
            return null;
        }
        return Json.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    private BufferedImage image(String name, int width, int height) throws IOException {
        byte[] bytes = entries.get(name);
        if (bytes == null) {
            problems.add("missing " + name);
            return null;
        }
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        if (image == null || image.getWidth() != width || image.getHeight() != height) {
            problems.add(name + " is not a " + width + "x" + height + " PNG");
            return null;
        }
        return image;
    }

    private void flat(String name, BufferedImage image, int left, int top, int width, int height, int[] rgb) {
        int expected = 0xFF000000 | rgb[0] << 16 | rgb[1] << 8 | rgb[2];
        for (int y = top; y < top + height; y++) {
            for (int x = left; x < left + width; x++) {
                if (image.getRGB(x, y) != expected) {
                    problems.add(String.format("%s pixel %d,%d is %08X, the spec says %08X",
                            name, x, y, image.getRGB(x, y), expected));
                    return;
                }
            }
        }
    }
}
