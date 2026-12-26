package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

record BrokenPacks(byte[] missingTexture, byte[] invalidJson, byte[] missingItemAndFont, byte[] filteredDefaultFont,
        byte[] working) {

    static final String TEXTURE = "vitaminmcp:item/coin";
    static final String TEXTURE_FILE = "assets/vitaminmcp/textures/item/coin.png";
    static final String BROKEN_JSON = "vitaminmcp:models/item/gem.json";
    static final String BROKEN_JSON_FILE = "assets/vitaminmcp/models/item/gem.json";
    static final String ITEM = "vitaminmcp:badge";
    static final String ITEM_FILE = "assets/vitaminmcp/items/badge.json";
    static final String ITEM_AS_MODEL_FILE = "assets/vitaminmcp/models/item/badge.json";
    static final String ITEM_MODEL = "vitaminmcp:item/badge_face";
    static final String FONT = "vitaminmcp:runes";
    static final String FONT_FILE = "assets/vitaminmcp/font/runes.json";
    static final String CHARACTER = "\ue600";
    static final String GLYPH = "minecraft:default U+E600";
    static final String GLYPH_FILE = "assets/minecraft/font/default.json";
    static final String GLYPH_TEXTURE_FILE = "assets/vitaminmcp/textures/font/seal.png";

    static BrokenPacks read(Path directory) throws IOException {
        Map<String, byte[]> missingTexture = files(directory.resolve("missing-texture"));
        Map<String, byte[]> invalidJson = files(directory.resolve("invalid-json"));
        Map<String, byte[]> missingItemAndFont = files(directory.resolve("missing-item-and-font"));
        Map<String, byte[]> working = new TreeMap<>(missingTexture);
        working.putAll(invalidJson);
        working.putAll(missingItemAndFont);
        working.put(TEXTURE_FILE, Png.opaque(16, 16, (x, y) -> 0xE0C830));
        working.put(BROKEN_JSON_FILE, Pack.json(Map.of(
                "parent", "minecraft:item/generated", "textures", Map.of("layer0", TEXTURE))));
        working.put(ITEM_FILE, Pack.json(Map.of(
                "model", Map.of("type", "minecraft:model", "model", ITEM_MODEL))));
        working.put(ITEM_AS_MODEL_FILE, Pack.json(Map.of("parent", ITEM_MODEL)));
        working.put(FONT_FILE, Pack.json(Map.of("providers", List.of(
                Map.of("type", "reference", "id", "minecraft:include/default")))));
        working.put(GLYPH_TEXTURE_FILE, Png.opaque(8, 8, (x, y) -> 0xFFFFFF));
        working.put(GLYPH_FILE, Pack.json(Map.of("providers", List.of(Map.of(
                "type", "bitmap", "file", "vitaminmcp:font/seal.png",
                "height", 8, "ascent", 7, "chars", List.of(CHARACTER))))));
        return new BrokenPacks(Pack.zip(missingTexture), Pack.zip(invalidJson), Pack.zip(missingItemAndFont),
                Pack.zip(files(directory.resolve("filtered-default-font"))), Pack.zip(working));
    }

    static boolean concerns(String subject) {
        return Stream.of("item/coin", "item/gem", ITEM, "vitaminmcp:item/badge", FONT, GLYPH)
                .anyMatch(subject::contains);
    }

    private static Map<String, byte[]> files(Path directory) throws IOException {
        List<Path> files;
        try (Stream<Path> walked = Files.walk(directory)) {
            files = walked.filter(Files::isRegularFile).toList();
        }
        Map<String, byte[]> entries = new TreeMap<>();
        for (Path file : files) {
            entries.put(directory.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
        }
        return entries;
    }
}
