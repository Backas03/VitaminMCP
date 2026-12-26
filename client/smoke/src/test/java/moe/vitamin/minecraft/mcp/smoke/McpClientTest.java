package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class McpClientTest {

    @TempDir
    Path directory;

    private McpClient start() {
        return McpClient.start(List.of(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("java.class.path"), FakeMcpProcess.class.getName()),
                directory, directory.resolve("mcp.log"), Duration.ofSeconds(60));
    }

    @Test
    void readsTheTextAndImageBlocksOfAToolCall() {
        try (McpClient mcp = start()) {
            assertEquals(List.of("client_inspect"), mcp.tools());
            Mcp.Reply reply = mcp.call("client_inspect", Map.of());
            assertFalse(reply.error());
            assertEquals(directory.toString(), reply.text());
            assertEquals("image/png", reply.images().getFirst().mimeType());
            assertArrayEquals(new byte[] {1, 2, 3}, reply.images().getFirst().data());
        }
    }

    @Test
    void startsTheServerWithARunnerThatExistsButIsNoProgram() throws IOException {
        try (McpClient mcp = start()) {
            Path runner = Path.of(mcp.call("runner", Map.of()).text());
            assertTrue(Files.isRegularFile(runner), runner.toString());
            assertEquals(0, Files.size(runner));
        }
    }

    @Test
    void reportsAToolError() {
        try (McpClient mcp = start()) {
            Mcp.Reply reply = mcp.call("broken", Map.of());
            assertTrue(reply.error());
            assertEquals("no_client", reply.text());
        }
    }
}
