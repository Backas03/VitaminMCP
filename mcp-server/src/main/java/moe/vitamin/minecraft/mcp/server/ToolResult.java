package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

record ToolResult(JsonNode payload, List<Image> images) {

    ToolResult {
        images = List.copyOf(images);
    }

    static ToolResult of(JsonNode payload) {
        return new ToolResult(payload, List.of());
    }

    record Image(String mimeType, byte[] data) {
    }
}
