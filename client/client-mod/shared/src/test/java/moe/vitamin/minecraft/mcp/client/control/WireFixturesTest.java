package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import moe.vitamin.minecraft.mcp.contract.client.ActFailure;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.junit.jupiter.api.Test;

class WireFixturesTest {

    private static final Path FIXTURES = Path.of(System.getProperty("client.wire.fixtures"));
    private static final Gson JSON = ControlServer.JSON;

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
        assertEquals(new ScreenshotRequest(10_000, "none", 1920, 1080, 2),
                ScreenshotBody.parse(read("screenshot-resized-request.json").toString()));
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
            if (name.startsWith("error-act-")) {
                return JSON.toJsonTree(refusal.after(error.get("ticks").getAsInt(),
                        JSON.fromJson(written, ActFailure.class).results()).progress());
            }
            return json;
        }
        if (name.equals("act-release-request.json")) {
            return JSON.toJsonTree(ActBody.release(written.toString()));
        }
        if (name.startsWith("act-") && name.endsWith("request.json")) {
            return withTypes(ActBody.request(written.toString()));
        }
        if (name.equals("rejoin-request.json")) {
            return JSON.toJsonTree(RejoinBody.parse(written.toString()));
        }
        if (name.startsWith("screenshot-") && name.endsWith("request.json")) {
            return new Gson().toJsonTree(ScreenshotBody.parse(written.toString()));
        }
        if (name.equals("record-request.json")) {
            return JSON.toJsonTree(RecordBody.parse(written.toString()));
        }
        Class<?> type = name.startsWith("hello-") ? ClientHello.class
                : name.startsWith("state-") ? ClientState.class
                : name.startsWith("diagnostics-") ? ClientDiagnostics.class
                : name.startsWith("act-") ? ActResult.class
                : name.startsWith("screenshot-") ? Screenshot.class
                : name.startsWith("rejoin-") ? RejoinReply.class
                : name.startsWith("recording-") ? Recording.class
                : name.endsWith("request.json") ? WaitRequest.class : WaitReply.class;
        return JSON.toJsonTree(JSON.fromJson(written, type));
    }

    private static JsonObject withTypes(ActRequest request) {
        JsonArray steps = new JsonArray();
        for (ActStep step : request.steps()) {
            JsonObject typed = new JsonObject();
            typed.addProperty("type", step.type());
            JSON.toJsonTree(step).getAsJsonObject().asMap().forEach(typed::add);
            steps.add(typed);
        }
        JsonObject json = JSON.toJsonTree(request).getAsJsonObject();
        json.add("steps", steps);
        if (!request.joining()) {
            json.remove("joining");
        }
        return json;
    }

    static JsonElement read(String name) throws IOException {
        return JsonParser.parseString(Files.readString(FIXTURES.resolve(name)));
    }
}
