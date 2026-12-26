package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.junit.jupiter.api.Test;

class WireFixturesTest {

    private static final Path FIXTURES = Path.of(System.getProperty("client.wire.fixtures"));
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();

    @Test
    void everyFixtureSurvivesTheTripThroughItsRecord() throws IOException {
        List<Path> fixtures;
        try (Stream<Path> files = Files.list(FIXTURES)) {
            fixtures = files.sorted().toList();
        }
        assertFalse(fixtures.isEmpty());
        for (Path fixture : fixtures) {
            String name = fixture.getFileName().toString();
            JsonElement written = read(name);
            assertEquals(written.toString(), again(name, written).toString(), name);
        }
    }

    @Test
    void readsTheAgreedRequest() throws IOException {
        assertEquals(new ScreenshotRequest(10_000, "none"),
                ScreenshotBody.parse(read("screenshot-request.json").toString()));
    }

    private static JsonElement again(String name, JsonElement written) {
        if (name.startsWith("error-")) {
            JsonObject error = written.getAsJsonObject();
            Refusal refusal = new Refusal(
                    ClientError.of(error.get("error").getAsString()).orElseThrow(),
                    error.get("message").getAsString());
            JsonObject json = new JsonObject();
            json.addProperty("error", refusal.code());
            json.addProperty("message", refusal.getMessage());
            return json;
        }
        Class<?> type = name.startsWith("hello-") ? ClientHello.class
                : name.startsWith("state-") ? ClientState.class
                : name.startsWith("diagnostics-") ? ClientDiagnostics.class
                : name.startsWith("screenshot-")
                        ? name.endsWith("request.json") ? ScreenshotRequest.class : Screenshot.class
                : name.endsWith("request.json") ? WaitRequest.class : WaitReply.class;
        return JSON.toJsonTree(JSON.fromJson(written, type));
    }

    static JsonElement read(String name) throws IOException {
        return JsonParser.parseString(Files.readString(FIXTURES.resolve(name)));
    }
}
