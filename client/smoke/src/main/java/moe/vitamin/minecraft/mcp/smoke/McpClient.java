package moe.vitamin.minecraft.mcp.smoke;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

final class McpClient implements Mcp {

    private static final String CLOSED = "\0closed";

    private final Process process;
    private final Writer input;
    private final Duration reply;
    private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
    private int sequence;

    private McpClient(Process process, Duration reply) {
        this.process = process;
        this.reply = reply;
        this.input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8);
        Thread reader = new Thread(() -> {
            try (BufferedReader output = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line = output.readLine(); line != null; line = output.readLine()) {
                    lines.add(line);
                }
            } catch (IOException e) {
                System.err.println("smoke: the MCP server output ended: " + e);
            } finally {
                lines.add(CLOSED);
            }
        }, "mcp-output");
        reader.setDaemon(true);
        reader.start();
    }

    static McpClient start(List<String> command, Path home, Path log, Duration reply) {
        ProcessBuilder builder = new ProcessBuilder(command)
                .redirectError(ProcessBuilder.Redirect.appendTo(new File(log.toString())));
        builder.environment().put("VITAMINMCP_HOME", home.toString());
        for (String inherited : List.of("VITAMINMCP_TOKEN", "VITAMINMCP_RUNNER_JAR", "VITAMINMCP_CLIENT_TOOLS")) {
            builder.environment().remove(inherited);
        }
        McpClient client;
        try {
            client = new McpClient(builder.start(), reply);
        } catch (IOException e) {
            throw new SmokeException("cannot start the MCP server: " + e);
        }
        try {
            client.request("initialize", Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                    "clientInfo", Map.of("name", "vitaminmcp-client-smoke", "version", "1")));
            client.send(Map.of("jsonrpc", "2.0", "method", "notifications/initialized"));
        } catch (RuntimeException e) {
            client.close();
            throw e;
        }
        return client;
    }

    @Override
    public List<String> tools() {
        return Json.array(request("tools/list", Map.of()).get("tools")).stream()
                .map(tool -> (String) Json.object(tool).get("name"))
                .toList();
    }

    @Override
    public Reply call(String tool, Map<String, Object> arguments) {
        Map<String, Object> result = request("tools/call", Map.of("name", tool, "arguments", arguments));
        StringBuilder text = new StringBuilder();
        List<Image> images = new ArrayList<>();
        for (Object element : Json.array(result.get("content"))) {
            Map<String, Object> content = Json.object(element);
            if ("image".equals(content.get("type"))) {
                images.add(new Image((String) content.get("mimeType"),
                        Base64.getDecoder().decode((String) content.get("data"))));
            } else {
                text.append(content.get("text"));
            }
        }
        return new Reply(Boolean.TRUE.equals(result.get("isError")), text.toString(), images);
    }

    @Override
    public void close() {
        try {
            input.close();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (IOException e) {
            process.destroyForcibly();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }

    private void send(Map<String, Object> message) {
        try {
            input.write(Json.write(message));
            input.write('\n');
            input.flush();
        } catch (IOException e) {
            throw new SmokeException("cannot write to the MCP server: " + e);
        }
    }

    private Map<String, Object> request(String method, Map<String, Object> parameters) {
        long id = ++sequence;
        send(Map.of("jsonrpc", "2.0", "id", id, "method", method, "params", parameters));
        long deadline = System.nanoTime() + reply.toNanos();
        try {
            while (true) {
                String line = lines.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                if (line == null) {
                    throw new SmokeException("the MCP server did not answer " + method + " in " + reply.toSeconds() + "s");
                }
                if (CLOSED.equals(line)) {
                    lines.add(CLOSED);
                    throw new SmokeException("the MCP server exited before answering " + method);
                }
                Map<String, Object> message = Json.object(Json.parse(line));
                if (message.get("id") instanceof Number number && number.longValue() == id) {
                    if (message.get("error") != null) {
                        throw new SmokeException(method + ": " + Json.write(message.get("error")));
                    }
                    return Json.object(message.get("result"));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted waiting for the MCP server");
        }
    }
}
