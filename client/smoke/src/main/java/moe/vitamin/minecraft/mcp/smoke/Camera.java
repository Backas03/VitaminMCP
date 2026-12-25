package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

interface Camera {

    void change(String set);

    record Taken(Duration took, List<String> problems) {
    }

    Taken take(Path file);
}
