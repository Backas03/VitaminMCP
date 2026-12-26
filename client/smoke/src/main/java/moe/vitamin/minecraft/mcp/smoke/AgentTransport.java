package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

final class AgentTransport implements Transport {

    private static final int WAIT_MILLIS = 30_000;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final URI endpoint;
    private final String token;

    AgentTransport(int port, String token) {
        this.endpoint = URI.create("http://127.0.0.1:" + Guard.port(port) + "/mcp");
        this.token = token;
    }

    static AgentTransport fromHandshake(Path home, int port) throws IOException {
        Path file = home.resolve("agents").resolve(Guard.port(port) + ".properties");
        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            properties.load(in);
        }
        if (!Integer.toString(port).equals(properties.getProperty("mcp-port"))) {
            throw new SmokeException(file + " does not describe an agent on port " + port);
        }
        String token = properties.getProperty("token", "");
        if (token.isBlank()) {
            throw new SmokeException(file + " holds no token");
        }
        return new AgentTransport(port, token);
    }

    @Override
    public void run(List<String> commands) {
        commands.forEach(this::execute);
    }

    @Override
    public boolean reaches(String condition, Duration within) {
        long deadline = System.nanoTime() + within.toNanos();
        do {
            if (execute("execute if " + condition).stream().anyMatch(line -> line.contains("Test passed"))) {
                return true;
            }
        } while (System.nanoTime() - deadline < 0);
        return false;
    }

    private List<String> execute(String command) {
        Map<String, Object> result = call("command_exec", Map.of("command", command));
        List<String> output = result.get("output") == null
                ? List.of()
                : Json.array(result.get("output")).stream().map(String::valueOf).toList();
        if (!Boolean.TRUE.equals(result.get("dispatched"))) {
            throw new SmokeException("command refused: " + command + " -> " + result.get("reason"));
        }
        Transport.rejectFailure(command, output);
        return output;
    }

    @Override
    public void awaitPlayer(String name) {
        waitFor("player_online", Map.of("name", name));
    }

    @Override
    public void awaitPlayerAt(String name, double x, double y, double z) {
        waitFor("player_near", Map.of("name", name, "x", x, "y", y, "z", z, "distance", 0.5));
    }

    @Override
    public void awaitBlock(int x, int y, int z, String block) {
        waitFor("block_is", Map.of("x", x, "y", y, "z", z,
                "material", block.substring(block.indexOf(':') + 1).toUpperCase(java.util.Locale.ROOT)));
    }

    @Override
    public void awaitTicks(int ticks) {
        waitFor("ticks", Map.of("count", ticks));
    }

    @Override
    public void close() {
        http.close();
    }

    private void waitFor(String condition, Map<String, Object> parameters) {
        Map<String, Object> arguments = new LinkedHashMap<>(parameters);
        arguments.put("condition", condition);
        arguments.put("timeoutMillis", WAIT_MILLIS);
        if (!Boolean.TRUE.equals(call("wait_for", arguments).get("matched"))) {
            throw new SmokeException("the server never reached " + condition + " " + parameters);
        }
    }

    private Map<String, Object> call(String tool, Map<String, Object> arguments) {
        String body = Json.write(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call",
                "params", Map.of("name", tool, "arguments", arguments)));
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(90))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new SmokeException(tool + ": the agent returned HTTP " + response.statusCode());
            }
            Map<String, Object> reply = Json.object(Json.parse(response.body()));
            if (reply.containsKey("error")) {
                throw new SmokeException(tool + ": " + Json.write(reply.get("error")));
            }
            Map<String, Object> result = Json.object(reply.get("result"));
            String text = (String) Json.object(Json.array(result.get("content")).get(0)).get("text");
            if (Boolean.TRUE.equals(result.get("isError"))) {
                throw new SmokeException(tool + ": " + text);
            }
            return Json.object(Json.parse(text));
        } catch (IOException e) {
            throw new SmokeException(tool + ": cannot reach the agent at " + endpoint + " (" + e + ")");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted calling " + tool);
        }
    }
}
