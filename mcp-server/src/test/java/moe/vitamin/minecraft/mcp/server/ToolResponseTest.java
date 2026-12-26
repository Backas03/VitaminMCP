package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.JsonSerializable;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.jsontype.TypeSerializer;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

class ToolResponseTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String CALL =
            "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"any\",\"arguments\":{}}}";

    @Test
    void responseWithoutImagesIsByteForByteUnchanged() {
        VitaminMcpServer server = new VitaminMcpServer((name, arguments) ->
                ToolResult.of(MAPPER.createObjectNode().put("text", "한글 \"quoted\"\n").put("n", 1)));

        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[{\"type\":\"text\","
                        + "\"text\":\"{\\\"text\\\":\\\"한글 \\\\\\\"quoted\\\\\\\"\\\\n\\\",\\\"n\\\":1}\"}],"
                        + "\"isError\":false}}",
                server.handle(CALL).toString());
    }

    @Test
    void errorResponseFromARealToolIsByteForByteUnchanged() {
        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":[{\"type\":\"text\","
                        + "\"text\":\"Unknown tool: any\"}],\"isError\":true}}",
                new VitaminMcpServer().handle(CALL).toString());
    }

    @Test
    void imagesFollowTheTextBlockInOrder() {
        VitaminMcpServer server = new VitaminMcpServer((name, arguments) -> new ToolResult(
                MAPPER.createObjectNode(),
                List.of(new ToolResult.Image("image/png", new byte[] {1, 2, 3}),
                        new ToolResult.Image("image/jpeg", new byte[] {4}))));

        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":7,\"result\":{\"content\":["
                        + "{\"type\":\"text\",\"text\":\"{}\"},"
                        + "{\"type\":\"image\",\"data\":\"AQID\",\"mimeType\":\"image/png\"},"
                        + "{\"type\":\"image\",\"data\":\"BA==\",\"mimeType\":\"image/jpeg\"}],"
                        + "\"isError\":false}}",
                server.handle(CALL).toString());
    }

    @Test
    void stdioSendsALargeImageWholeOnOneLine() throws IOException {
        byte[] png = noisePng();
        ByteArrayOutputStream output = new ByteArrayOutputStream();

        new VitaminMcpServer(returning(png)).run(
                new ByteArrayInputStream((CALL + "\n" + CALL + "\n").getBytes(StandardCharsets.UTF_8)),
                output);

        List<String> lines = output.toString(StandardCharsets.UTF_8).lines().toList();
        assertEquals(2, lines.size());
        for (String line : lines) {
            assertImage(png, line);
        }
    }

    @Test
    void httpSendsALargeImageWhole() throws Exception {
        byte[] png = noisePng();
        try (VitaminMcpHttpServer server = new VitaminMcpHttpServer(0, Duration.ofHours(1),
                System::nanoTime, () -> new VitaminMcpServer(returning(png)))) {
            server.start();
            URI endpoint = URI.create("http://127.0.0.1:" + server.port() + "/mcp");
            HttpClient client = HttpClient.newHttpClient();
            List<HttpResponse<String>> responses = new ArrayList<>();
            responses.add(post(client, endpoint, "{\"jsonrpc\":\"2.0\",\"id\":1,"
                    + "\"method\":\"initialize\",\"params\":{}}", null));
            String session = responses.get(0).headers()
                    .firstValue(VitaminMcpHttpServer.SESSION_HEADER).orElseThrow();

            HttpResponse<String> response = post(client, endpoint, CALL, session);

            assertEquals(200, response.statusCode());
            assertImage(png, response.body());
        }
    }

    @Test
    void anAnswerThatCannotBeWrittenBecomesAnError() {
        ObjectNode response = MAPPER.createObjectNode().put("jsonrpc", "2.0").put("id", 7);
        response.putPOJO("result", new JsonSerializable.Base() {
            @Override
            public void serialize(JsonGenerator json, SerializerProvider provider) {
                throw new OutOfMemoryError("Java heap space");
            }

            @Override
            public void serializeWithType(
                    JsonGenerator json, SerializerProvider provider, TypeSerializer type) {
                serialize(json, provider);
            }
        });

        assertEquals("{\"jsonrpc\":\"2.0\",\"id\":7,\"error\":{\"code\":-32603,"
                        + "\"message\":\"Java heap space\"}}",
                new String(VitaminMcpServer.written(response), StandardCharsets.UTF_8));
    }

    private static BiFunction<String, JsonNode, ToolResult> returning(byte[] png) {
        return (name, arguments) -> new ToolResult(MAPPER.createObjectNode(),
                List.of(new ToolResult.Image("image/png", png)));
    }

    private static void assertImage(byte[] expected, String response) throws IOException {
        JsonNode image = MAPPER.readTree(response).path("result").path("content").path(1);
        assertArrayEquals(expected, Base64.getDecoder().decode(image.path("data").asText()));
    }

    private static HttpResponse<String> post(
            HttpClient client, URI endpoint, String body, String session) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (session != null) {
            request.header(VitaminMcpHttpServer.SESSION_HEADER, session);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static byte[] noisePng() throws IOException {
        BufferedImage image = new BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB);
        Random random = new Random(1);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageIO.write(image, "png", bytes);
        byte[] png = bytes.toByteArray();
        assertTrue(png.length > 5_000_000, "expected a worst-case image, got " + png.length);
        return png;
    }
}
