package moe.vitamin.minecraft.mcp.smoke;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

final class FakeMcpProcess {

    private FakeMcpProcess() {
    }

    public static void main(String[] args) throws IOException {
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = input.readLine(); line != null; line = input.readLine()) {
            Map<String, Object> request = Json.object(Json.parse(line));
            if (request.get("id") == null) {
                continue;
            }
            Object result = switch ((String) request.get("method")) {
                case "initialize" -> Map.of("protocolVersion", "2025-06-18");
                case "tools/list" -> Map.of("tools", List.of(Map.of("name", "client_inspect")));
                default -> call(Json.object(request.get("params")));
            };
            System.out.println(Json.write(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result)));
        }
    }

    private static Object call(Map<String, Object> parameters) {
        if ("broken".equals(parameters.get("name"))) {
            return Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "no_client")));
        }
        if ("runner".equals(parameters.get("name"))) {
            return Map.of("isError", false, "content", List.of(
                    Map.of("type", "text", "text", System.getenv("VITAMINMCP_RUNNER_JAR"))));
        }
        return Map.of("isError", false, "content", List.of(
                Map.of("type", "text", "text", System.getenv("VITAMINMCP_HOME")),
                Map.of("type", "image", "mimeType", "image/png", "data", "AQID")));
    }
}
