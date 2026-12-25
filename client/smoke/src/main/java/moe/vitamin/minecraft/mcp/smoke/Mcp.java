package moe.vitamin.minecraft.mcp.smoke;

import java.util.List;
import java.util.Map;

interface Mcp extends AutoCloseable {

    record Image(String mimeType, byte[] data) {
    }

    record Reply(boolean error, String text, List<Image> images) {
    }

    List<String> tools();

    Reply call(String tool, Map<String, Object> arguments);

    @Override
    void close();
}
