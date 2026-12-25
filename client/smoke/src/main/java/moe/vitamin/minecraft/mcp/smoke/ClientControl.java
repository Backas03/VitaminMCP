package moe.vitamin.minecraft.mcp.smoke;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

final class ClientControl implements AutoCloseable {

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final String base;
    private final String token;

    ClientControl(int port, String token) {
        this.base = "http://127.0.0.1:" + Guard.port(port);
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("marker.token (or MARKER_TOKEN) is required");
        }
        this.token = token;
    }

    Map<String, Object> state() {
        return send("GET", "/state");
    }

    Path capture(String name) {
        Map<String, Object> reply = send("POST", "/capture?name=" + URLEncoder.encode(name, StandardCharsets.UTF_8));
        return Path.of((String) reply.get("file"));
    }

    Map<String, Object> input(List<Map<String, Object>> steps) {
        return send("POST", "/input", Json.write(Map.of("steps", steps)));
    }

    void quit() {
        send("POST", "/quit");
    }

    @Override
    public void close() {
        http.close();
    }

    private Map<String, Object> send(String method, String path) {
        return send(method, path, "");
    }

    private Map<String, Object> send(String method, String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Authorization", "Bearer " + token)
                .timeout(Duration.ofSeconds(60))
                .method(method, HttpRequest.BodyPublishers.ofString(body))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() / 100 != 2) {
                throw new SmokeException("client " + method + " " + path + " -> HTTP "
                        + response.statusCode() + " " + response.body());
            }
            return response.body().isBlank() ? Map.of() : Json.object(Json.parse(response.body()));
        } catch (IOException e) {
            throw new SmokeException("client " + method + " " + path + " failed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted calling the client");
        }
    }
}
