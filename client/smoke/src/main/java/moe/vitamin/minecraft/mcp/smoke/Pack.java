package moe.vitamin.minecraft.mcp.smoke;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

final class Pack {

    static final int LAST_PRE_MINOR_FORMAT = 64;
    static final String METADATA = "pack.mcmeta";

    private Pack() {
    }

    static byte[] build(Spec spec, Path formats) throws IOException {
        return zip(entries(spec, Json.object(Json.parse(Files.readString(formats)))));
    }

    static byte[] zip(Map<String, byte[]> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, byte[]> file : entries.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                CRC32 crc = new CRC32();
                crc.update(file.getValue());
                entry.setMethod(ZipEntry.STORED);
                entry.setSize(file.getValue().length);
                entry.setCompressedSize(file.getValue().length);
                entry.setCrc(crc.getValue());
                entry.setTimeLocal(LocalDateTime.of(2000, 1, 1, 0, 0));
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private static Map<String, byte[]> entries(Spec spec, Map<String, Object> formats) throws IOException {
        Map<String, byte[]> entries = new TreeMap<>();
        entries.put(METADATA, json(metadata(spec, formats)));

        Map<String, Object> provider = new LinkedHashMap<>(Json.object(spec.get("guiMarker", "provider")));
        entries.put(spec.text("guiMarker", "fontFile"), json(Map.of("providers", List.of(provider))));

        int width = spec.integer("guiMarker", "texture", "width");
        int height = spec.integer("guiMarker", "texture", "height");
        int left = rgb(spec.rgb("guiMarker", "glyphs", "a", "rgb"));
        int right = rgb(spec.rgb("guiMarker", "glyphs", "b", "rgb"));
        entries.put(spec.text("guiMarker", "texture", "file"),
                Png.opaque(width, height, (x, y) -> x < width / 2 ? left : right));

        int blockWidth = spec.integer("worldMarker", "texture", "width");
        int blockHeight = spec.integer("worldMarker", "texture", "height");
        for (String set : spec.texts("colorSets")) {
            List<String> quadrants = spec.texts("worldMarker", "quadrants", set);
            entries.put(spec.text("worldMarker", "textures", set), Png.opaque(blockWidth, blockHeight, (x, y) -> {
                int quadrant = (y < blockHeight / 2 ? 0 : 2) + (x < blockWidth / 2 ? 0 : 1);
                return rgb(spec.rgb("worldMarker", "palette", quadrants.get(quadrant)));
            }));
            entries.put(spec.text("worldMarker", "models", set), json(model(spec.text("worldMarker", "textures", set))));
        }
        return entries;
    }

    static Map<String, Object> metadata(Spec spec, Map<String, Object> formats) {
        int lowest = Integer.MAX_VALUE;
        int highest = 0;
        for (String version : spec.texts("versions")) {
            Object format = Json.object(formats.get("formats")).get(version);
            if (format == null) {
                throw new IllegalStateException("No resource pack format recorded for " + version);
            }
            lowest = Math.min(lowest, ((Number) format).intValue());
            highest = Math.max(highest, ((Number) format).intValue());
        }
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("description", formats.get("description"));
        pack.put("min_format", lowest);
        pack.put("max_format", highest);
        if (lowest <= LAST_PRE_MINOR_FORMAT) {
            pack.put("pack_format", lowest);
            pack.put("supported_formats", List.of(lowest, highest));
        }
        return Map.of("pack", pack);
    }

    static Map<String, Object> model(String textureFile) {
        String texture = resourceId(textureFile);
        Map<String, Object> faces = new LinkedHashMap<>();
        for (String face : List.of("down", "up", "north", "south", "west", "east")) {
            Map<String, Object> definition = new LinkedHashMap<>();
            definition.put("texture", "#marker");
            definition.put("cullface", face);
            faces.put(face, definition);
        }
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("from", List.of(0, 0, 0));
        element.put("to", List.of(16, 16, 16));
        element.put("shade", false);
        element.put("faces", faces);
        Map<String, Object> textures = new LinkedHashMap<>();
        textures.put("marker", texture);
        textures.put("particle", texture);
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("ambientocclusion", false);
        model.put("textures", textures);
        model.put("elements", List.of(element));
        return model;
    }

    static String resourceId(String textureFile) {
        String[] parts = textureFile.split("/", 4);
        return parts[1] + ":" + parts[3].substring(0, parts[3].length() - ".png".length());
    }

    private static int rgb(int[] channels) {
        return channels[0] << 16 | channels[1] << 8 | channels[2];
    }

    static byte[] json(Object value) {
        return (Json.write(value) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
