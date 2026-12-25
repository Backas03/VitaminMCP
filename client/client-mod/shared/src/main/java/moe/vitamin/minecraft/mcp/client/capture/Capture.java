package moe.vitamin.minecraft.mcp.client.capture;

import java.nio.file.Path;

public record Capture(Path file, long frame, int width, int height) {
}
