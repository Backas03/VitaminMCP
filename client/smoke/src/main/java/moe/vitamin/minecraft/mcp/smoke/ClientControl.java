package moe.vitamin.minecraft.mcp.smoke;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

final class ClientControl implements AutoCloseable {

    record Response(int status, String body) {
    }

    record WindowPicture(BufferedImage image, int drawnWidth, int drawnHeight, int drawnGuiScale) {

        private static final int CHANNELS = 3;

        static WindowPicture of(Map<String, Object> reply) {
            int width = whole(reply, "width");
            int height = whole(reply, "height");
            byte[] rgb = Base64.getDecoder().decode((String) reply.get("rgbFromTheBottom"));
            BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int at = ((height - 1 - y) * width + x) * CHANNELS;
                    image.setRGB(x, y, (rgb[at] & 255) << 16 | (rgb[at + 1] & 255) << 8 | rgb[at + 2] & 255);
                }
            }
            return new WindowPicture(image, whole(reply, "drawnWidth"), whole(reply, "drawnHeight"),
                    whole(reply, "drawnGuiScale"));
        }

        boolean draws(int width, int height, int guiScale) {
            return drawnWidth == width && drawnHeight == height && drawnGuiScale == guiScale;
        }

        private static int whole(Map<String, Object> reply, String field) {
            return ((Number) reply.get(field)).intValue();
        }
    }

    static final int SCREENSHOT_TIMEOUT_MILLIS = 60_000;
    private static final Duration NEXT_FRAME = Duration.ofSeconds(60);

    private final HttpClient http = HttpClient.newBuilder()
            .proxy(HttpClient.Builder.NO_PROXY)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final String base;
    private final String token;

    ClientControl(int port, String token) {
        this.base = "http://127.0.0.1:" + Guard.port(port);
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("a client token is required");
        }
        this.token = token;
    }

    static final String LOADING = "The game is loading resources";

    Map<String, Object> hello() {
        return send("GET", "/v1/hello", "");
    }

    String phase() {
        return (String) hello().get("phase");
    }

    Screenshot screenshot() {
        return Screenshot.of(send("POST", "/v1/screenshot", screenshotRequest()));
    }

    Screenshot screenshot(Integer width, Integer height, Integer guiScale) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("timeoutMillis", SCREENSHOT_TIMEOUT_MILLIS);
        request.put("width", width);
        request.put("height", height);
        request.put("guiScale", guiScale);
        request.values().removeIf(Objects::isNull);
        return Screenshot.of(send("POST", "/v1/screenshot", Json.write(request)));
    }

    WindowPicture window() {
        return WindowPicture.of(send("GET", "/harness/window", ""));
    }

    Screenshot capture(Path file) {
        return save(screenshot(), file);
    }

    static Screenshot save(Screenshot shot, Path file) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, shot.png());
        } catch (IOException e) {
            throw new SmokeException("cannot write " + file + ": " + e);
        }
        return shot;
    }

    Map<String, Object> state() {
        return send("GET", "/harness/state", "");
    }

    Map<String, Object> input(List<Map<String, Object>> steps) {
        return send("POST", "/harness/input", Json.write(Map.of("steps", steps)));
    }

    boolean inputUnlessLoading(List<Map<String, Object>> steps) {
        try {
            input(steps);
        } catch (Refused refused) {
            if (refused.code().equals(ActAnswers.INPUT_IGNORED) && refused.getMessage().contains(LOADING)) {
                return false;
            }
            throw refused;
        }
        awaitNextFrame();
        return true;
    }

    void awaitNextFrame() {
        long drawnBefore = frame();
        Await.until("the game to draw its next frame", NEXT_FRAME, () -> frame() > drawnBefore ? true : null);
    }

    long frame() {
        return ((Number) state().get("frame")).longValue();
    }

    void inputOnceLoaded(Duration within, List<Map<String, Object>> steps) {
        Await.until("the game to finish loading resources and take input", within,
                () -> inputUnlessLoading(steps) ? true : null);
    }

    Response act(String body) {
        return probe("POST", "/v1/act", body, null, Map.of());
    }

    void release(String holder) {
        send("DELETE", "/v1/act", Json.write(Map.of("holder", holder)));
    }

    Map<String, Object> record() {
        return send("POST", "/v1/record", "");
    }

    Map<String, Object> stopRecording() {
        return send("DELETE", "/v1/record", "");
    }

    byte[] recorded(String id) {
        HttpResponse<byte[]> response = exchange("GET", "/v1/record/frames?recording=" + id, "", null, Map.of(),
                HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new SmokeException("the frames were refused with HTTP " + response.statusCode());
        }
        return response.body();
    }

    void quit() {
        send("POST", "/harness/quit", "");
    }

    static String screenshotRequest() {
        return "{\"timeoutMillis\":" + SCREENSHOT_TIMEOUT_MILLIS + ",\"annotate\":\"none\"}";
    }

    Response probe(String method, String path, String body, String bearer, Map<String, String> headers) {
        HttpResponse<String> response = exchange(
                method, path, body, bearer, headers, HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body());
    }

    private <T> HttpResponse<T> exchange(String method, String path, String body, String bearer,
            Map<String, String> headers, HttpResponse.BodyHandler<T> reader) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Authorization", "Bearer " + (bearer == null ? token : bearer))
                .timeout(Duration.ofSeconds(90))
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        try {
            return http.send(request.build(), reader);
        } catch (IOException e) {
            throw new SmokeException("client " + method + " " + path + " failed: " + e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SmokeException("interrupted calling the client");
        }
    }

    @Override
    public void close() {
        http.close();
    }

    private Map<String, Object> send(String method, String path, String body) {
        Response response = probe(method, path, body, null, Map.of());
        if (response.status() / 100 != 2) {
            throw new Refused("client " + method + " " + path + " -> HTTP "
                    + response.status() + " " + response.body(), code(response.body()));
        }
        return response.body().isBlank() ? Map.of() : Json.object(Json.parse(response.body()));
    }

    static String code(String body) {
        try {
            return Json.object(Json.parse(body)).get("error") instanceof String code ? code : "";
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}
