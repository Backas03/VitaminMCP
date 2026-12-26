package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

record BrokenPacks(byte[] missingTexture, byte[] invalidJson, byte[] working) {

    static final String TEXTURE = "vitaminmcp:item/coin";
    static final String TEXTURE_FILE = "assets/vitaminmcp/textures/item/coin.png";
    static final String BROKEN_JSON = "vitaminmcp:models/item/gem.json";
    static final String BROKEN_JSON_FILE = "assets/vitaminmcp/models/item/gem.json";

    static BrokenPacks read(Path directory) throws IOException {
        Map<String, byte[]> missingTexture = files(directory.resolve("missing-texture"));
        Map<String, byte[]> invalidJson = files(directory.resolve("invalid-json"));
        Map<String, byte[]> working = new TreeMap<>(missingTexture);
        working.putAll(invalidJson);
        working.put(TEXTURE_FILE, Png.opaque(16, 16, (x, y) -> 0xE0C830));
        working.put(BROKEN_JSON_FILE, Pack.json(Map.of(
                "parent", "minecraft:item/generated", "textures", Map.of("layer0", TEXTURE))));
        return new BrokenPacks(Pack.zip(missingTexture), Pack.zip(invalidJson), Pack.zip(working));
    }

    static boolean concerns(String subject) {
        return Stream.of("item/coin", "item/gem").anyMatch(subject::contains);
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
