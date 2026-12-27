package moe.vitamin.minecraft.mcp.smoke;

import java.util.List;
import java.util.Map;

interface Mcp extends AutoCloseable {

    record Image(String mimeType, byte[] data) {
    }

    record Reply(boolean error, String text, List<Image> images) {
    }

    interface Pending {

        boolean done();

        Reply await();

        void cancel();
    }

    List<String> tools();

    default Pending begin(String tool, Map<String, Object> arguments) {
        throw new SmokeException("this MCP client cannot leave a call running");
    }

    Reply call(String tool, Map<String, Object> arguments);

    default void kill() {
        close();
    }

    default List<ProcessHandle> processes() {
        return List.of();
    }

    @Override
    void close();
}
