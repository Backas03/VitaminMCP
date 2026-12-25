package moe.vitamin.minecraft.mcp.smoke;

import java.nio.file.Path;
import java.util.List;

interface Camera {

    void change(String set);

    List<String> take(Path file);
}
