package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

final class Fixtures {

    private Fixtures() {
    }

    static Map<String, Object> read(String name) {
        try {
            Path file = Path.of(System.getProperty("smoke.fixtures")).resolve(name + ".json");
            return new LinkedHashMap<>(Json.object(Json.parse(Files.readString(file))));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
