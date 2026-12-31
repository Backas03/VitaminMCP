package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientReadingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String TWO_TICKS =
            "wait_for {\"condition\":\"ticks\",\"count\":2,\"timeoutMillis\":5000}";

    @TempDir
    Path home;

    private String realHome;
    private VitaminMcpServer server;
    private StandInAgent agent;
    private StandInMod mod;

    @BeforeEach
    void start() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        server = new VitaminMcpServer(true, () -> home.resolve("no-runner"));
        agent = new StandInAgent();
        mod = new StandInMod(StandInMod.FIRST);
    }

    @AfterEach
    void stop() {
        if (realHome != null) {
            server.close();
            mod.close();
            agent.close();
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void stateIsReadAfterTwoTicksAndSaysWhoseItIs() throws IOException {
        startSession();
        List<Boolean> ticked = new ArrayList<>();
        mod.during = path -> {
            if ("/v1/state".equals(path)) {
                ticked.add(agent.asked(TWO_TICKS));
            }
        };

        JsonNode result = inspect("{\"what\":\"state\"}");

        JsonNode text = text(result);
        List<String> fields = new ArrayList<>();
        text.fieldNames().forEachRemaining(fields::add);
        assertEquals(List.of("client", "session", "pairedBy", "minecraftVersion", "phase",
                "visit", "synced", "syncSkipped", "frame", "fps", "focused", "minimized",
                "reloading", "terrainReady", "player", "screen", "hud"), fields);
        assertEquals("lobby", text.path("session").asText());
        assertEquals("uuid", text.path("pairedBy").asText());
        assertEquals(mod.state.path("screen"), text.path("screen"));
        assertEquals(mod.state.path("hud"), text.path("hud"));
        assertEquals(1, result.path("content").size());
        assertEquals(List.of(true), ticked);
        assertEquals(List.of(), mod.asked("/v1/screenshot"));
    }

    @Test
    void diagnosticsPassesOnTheCursorAndLimit() throws IOException {
        startSession();
        String cursor = "client-" + StandInMod.FIRST + ":42";

        JsonNode text = text(inspect("{\"what\":\"diagnostics\"}"));
        JsonNode readOn = text(inspect(
                "{\"what\":\"diagnostics\",\"cursor\":\"" + cursor + "\",\"limit\":7}"));

        assertEquals("lobby", text.path("session").asText());
        for (String field : List.of("reload", "packs", "problems", "problemsDropped",
                "disconnect", "log")) {
            assertEquals(mod.diagnostics.path(field), text.path(field), field);
        }
        assertFalse(readOn.has("packs"));
        assertFalse(readOn.has("problems"));
        assertEquals(mod.diagnostics.path("packs").size(), readOn.path("packCount").asInt());
        assertEquals(mod.diagnostics.path("problems").size()
                + mod.diagnostics.path("problemsDropped").asInt(),
                readOn.path("problemCount").asInt());
        assertEquals(mod.diagnostics.path("log"), readOn.path("log"));
        assertEquals(List.of("GET /v1/diagnostics?limit=50 ",
                "GET /v1/diagnostics?cursor=" + cursor + "&limit=7 "),
                mod.asked("/v1/diagnostics"));
        assertTrue(agent.asked(TWO_TICKS));
    }

    @Test
    void aFailedTickWaitIsSaidBesideTheClientsOwnReason() throws IOException {
        startSession();
        agent.ticks = false;
        mod.state.put("synced", false).put("syncSkipped", "no_reply");

        JsonNode state = text(inspect("{\"what\":\"state\"}"));
        JsonNode diagnostics = text(inspect("{\"what\":\"diagnostics\"}"));

        assertFalse(state.path("synced").asBoolean());
        assertEquals("agent_wait_failed,no_reply", state.path("syncSkipped").asText());
        assertFalse(diagnostics.path("synced").asBoolean());
        assertEquals("agent_wait_failed", diagnostics.path("syncSkipped").asText());
    }

    @Test
    void argumentsOfAnotherReadingAreRefusedAndNullsAreNot() throws IOException {
        startSession();
        for (String arguments : List.of(
                "{\"what\":\"state\",\"timeoutMillis\":1000}",
                "{\"what\":\"state\",\"annotate\":\"slots\"}",
                "{\"what\":\"state\",\"limit\":5}",
                "{\"what\":\"state\",\"width\":1920,\"height\":1080}",
                "{\"what\":\"diagnostics\",\"guiScale\":2}",
                "{\"what\":\"diagnostics\",\"annotate\":\"none\"}",
                "{\"what\":\"diagnostics\",\"region\":{\"x\":0,\"y\":0,\"width\":1,\"height\":1}}",
                "{\"what\":\"screenshot\",\"cursor\":\"client-1:2\"}",
                "{\"what\":\"record_start\",\"timeoutMillis\":1000}",
                "{\"what\":\"record_start\",\"width\":1920,\"height\":1080}",
                "{\"what\":\"record_stop\",\"cursor\":\"client-1:2\"}",
                "{\"what\":\"record_stop\",\"maxSeconds\":5}",
                "{\"maxSeconds\":5}",
                "{\"limit\":5}")) {
            assertRefused(inspect(arguments), "bad_request", "belongs to what=");
        }
        assertRefused(inspect("{\"annotate\":\"all\"}"), "bad_request", "none or slots");
        assertRefused(inspect("{\"width\":1920}"), "bad_request", "both or neither");
        assertRefused(inspect("{\"width\":7680,\"height\":4320}"), "bad_request", "3840x2160");
        assertRefused(inspect("{\"width\":1920.5,\"height\":1080}"), "bad_request", "'width'");
        assertRefused(inspect("{\"guiScale\":25}"), "bad_request", "guiScale must be from 0");
        assertRefused(inspect("{\"timeoutMillis\":60001}"), "bad_request", "timeoutMillis");
        for (String seconds : List.of("0", "61", "1.5", "\"5\"")) {
            assertRefused(inspect("{\"what\":\"record_start\",\"maxSeconds\":" + seconds + "}"),
                    "bad_request", "'maxSeconds'");
        }
        for (String limit : List.of("0", "201", "\"5\"", "1.5")) {
            assertRefused(inspect("{\"what\":\"diagnostics\",\"limit\":" + limit + "}"),
                    "bad_request", "limit");
        }
        assertRefused(inspect("{\"what\":\"diagnostics\",\"cursor\":\"logs:7\"}"),
                "bad_request", "nextCursor");
        assertEquals(1, mod.requests.size(), mod.requests.toString());

        text(inspect("{\"what\":\"state\",\"cursor\":null,\"limit\":null,\"region\":null}"));
    }

    @Test
    void aPictureOfAnotherSizeIsAskedForAndSaysTheScaleTheGameUsed() throws IOException {
        startSession();

        JsonNode answer = text(inspect("{\"width\":3440,\"height\":1440,\"guiScale\":9}"));

        assertEquals(List.of("POST /v1/screenshot {\"timeoutMillis\":10000,\"annotate\":\"none\","
                + "\"width\":3440,\"height\":1440,\"guiScale\":9}"), mod.asked("/v1/screenshot"));
        assertEquals(3, answer.path("guiScale").asInt());
        assertTrue(answer.path("resized").asBoolean());
        mod.screenshot.remove("guiScale");
        JsonNode plain = text(inspect("{}"));
        assertFalse(plain.has("guiScale"));
        assertFalse(plain.has("resized"));
    }

    @Test
    void aPictureSaysHowLargeTheGuiIsOnlyWhenTheScaleIsKnown() throws IOException {
        startSession();
        for (int[] size : new int[][] {{1920, 1080, 4, 480, 270}, {1280, 720, 3, 427, 240},
                {1366, 768, 3, 456, 256}, {854, 480, 1, 854, 480}}) {
            mod.shows(size[0], size[1]);
            mod.screenshot.put("guiScale", size[2]);
            for (String arguments : List.of("{}",
                    "{\"region\":{\"x\":0,\"y\":0,\"width\":100,\"height\":90}}")) {
                JsonNode answer = text(inspect(arguments));
                assertEquals(List.of(size[2], size[3], size[4]),
                        List.of(answer.path("guiScale").asInt(), answer.path("guiWidth").asInt(),
                                answer.path("guiHeight").asInt()), answer.toString());
            }
        }

        mod.screenshot.remove("guiScale");
        JsonNode old = text(inspect("{}"));
        assertFalse(old.has("guiScale") || old.has("guiWidth") || old.has("guiHeight"),
                old.toString());
    }

    @Test
    void theStateSaysHowLargeTheWindowIsWhenTheModDoes() throws IOException {
        startSession();
        assertFalse(text(inspect("{\"what\":\"state\"}")).has("window"));

        JsonNode window = StandInMod.fixture("state-window").path("window");
        mod.state.set("window", window);

        assertEquals(window, text(inspect("{\"what\":\"state\"}")).path("window"));
    }

    @Test
    void aModWithoutTheFeatureIsNotAskedAndTheUserIsToldToUpdateIt() throws IOException {
        startSession();
        mod.hello.putArray("features").add("screenshot");

        for (String arguments : List.of("{\"what\":\"state\"}", "{\"what\":\"diagnostics\"}",
                "{\"annotate\":\"slots\"}", "{\"width\":1920,\"height\":1080}",
                "{\"guiScale\":2}")) {
            assertRefused(inspect(arguments), "wire_mismatch", "update the client mod");
        }

        assertTrue(mod.requests.stream().allMatch(asked -> asked.startsWith("GET /v1/hello")),
                mod.requests.toString());
        text(inspect("{}"));
    }

    @Test
    void aReadingFromAClientThatKeepsMovingIsNotGiven() throws IOException {
        startSession();
        mod.during = path -> {
            if (!"/v1/hello".equals(path)) {
                mod.hello.put("visit", mod.hello.path("visit").asLong() + 2);
            }
        };

        for (String what : List.of("state", "diagnostics")) {
            JsonNode refused = inspect("{\"what\":\"" + what + "\"}");

            assertRefused(refused, "client_moved", "visit number");
            assertEquals(2, mod.asked("/v1/" + what).size());
        }
    }

    @Test
    void aReadingIsThrownAwayWhenTheClientIsThenOnADisallowedServer() throws IOException {
        startSession();
        mod.during = path -> {
            if ("/v1/state".equals(path)) {
                mod.hello.putNull("player");
                mod.hello.putObject("server").putNull("typed").putNull("connected")
                        .put("allowed", false);
            }
        };

        JsonNode refused = inspect("{\"what\":\"state\"}");

        assertRefused(refused, "server_not_allowed", "thrown away");
        assertFalse(refused.toString().contains("Shop"), refused.toString());

        assertRefused(inspect("{\"what\":\"diagnostics\"}"), "server_not_allowed",
                "allowed-servers");
        assertEquals(List.of(), mod.asked("/v1/diagnostics"));
    }

    @Test
    void annotatedSlotsAreDrawnOnTheImageSentAndNotOnTheFile() throws IOException {
        startSession();

        JsonNode plain = inspect("{}");
        JsonNode annotated = inspect("{\"annotate\":\"slots\"}");

        assertFalse(text(plain).has("slots"));
        JsonNode text = text(annotated);
        assertEquals(mod.screenshot.path("slots"), text.path("slots"));
        assertEquals(0, image(plain).getRGB(416, 178) & 0xFFFFFF);
        assertEquals(SlotNumbers.BORDER, image(annotated).getRGB(436, 178) & 0xFFFFFF);
        assertEquals(SlotNumbers.BORDER, image(annotated).getRGB(340, 274) & 0xFFFFFF);

        Path file = Path.of(text.path("file").asText());
        BufferedImage saved = ImageIO.read(file.toFile());
        for (int x = 0; x < saved.getWidth(); x++) {
            for (int y = 0; y < saved.getHeight(); y++) {
                assertEquals(0, saved.getRGB(x, y) & 0xFFFFFF);
            }
        }
        JsonNode record = MAPPER.readTree(
                Files.readAllBytes(file.resolveSibling("000002.json")));
        assertEquals(mod.screenshot.path("slots"), record.path("slots"));

        BufferedImage region = image(inspect("{\"annotate\":\"slots\",\"region\":"
                + "{\"x\":600,\"y\":250,\"width\":100,\"height\":100}}"));
        assertEquals(100, region.getWidth());
        assertEquals(SlotNumbers.BORDER, region.getRGB(24 + 31, 18) & 0xFFFFFF);
        assertEquals(SlotNumbers.BORDER, region.getRGB(24, 18 + 31) & 0xFFFFFF);
        assertEquals(0, region.getRGB(24 + 32, 18 + 32) & 0xFFFFFF);
    }

    @Test
    void aSlotTooSmallForItsNumberIsSaidAndTheRegionShowsIt() throws IOException {
        startSession();
        ObjectNode slot = (ObjectNode) mod.screenshot.path("slots").path(0);
        mod.screenshot.putArray("slots").add(slot.put("slot", 13).put("x", 600).put("y", 300)
                .put("width", 12).put("height", 12));

        JsonNode whole = text(inspect("{\"annotate\":\"slots\"}")).path("shown");
        assertEquals(1, whole.path("slotsWithoutNumber").asInt());
        assertTrue(whole.path("note").asText().contains("'region'"), whole.toString());

        JsonNode region = text(inspect("{\"annotate\":\"slots\",\"region\":"
                + "{\"x\":550,\"y\":250,\"width\":200,\"height\":200}}")).path("shown");
        assertFalse(region.has("slotsWithoutNumber"), region.toString());
        assertFalse(region.has("note"), region.toString());
    }

    @Test
    void annotatingAScreenWithoutSlotsSaysThereAreNone() throws IOException {
        startSession();
        mod.screenshot.putArray("slots");

        assertEquals(MAPPER.createArrayNode(),
                text(inspect("{\"annotate\":\"slots\"}")).path("slots"));
    }

    @Test
    void everyArgumentIsDescribed() {
        ObjectNode properties = MAPPER.createObjectNode();
        ClientTools.describe(properties);

        assertEquals("[\"screenshot\",\"state\",\"diagnostics\",\"record_start\","
                        + "\"record_stop\"]",
                properties.path("what").path("enum").toString());
        for (String argument : List.of("session", "client", "timeoutMillis", "region",
                "annotate", "width", "height", "guiScale", "cursor", "limit",
                "maxSeconds")) {
            assertFalse(properties.path(argument).path("description").asText().isEmpty(),
                    argument);
        }
    }

    private void startSession() throws IOException {
        text(call("session_start", MAPPER.createObjectNode()
                .put("session", "lobby")
                .put("host", "127.0.0.1")
                .put("port", 25565)
                .put("mcpPort", agent.port())
                .put("token", "agent-token")));
        agent.calls.clear();
    }

    private JsonNode inspect(String arguments) throws IOException {
        return call("client_inspect", MAPPER.readTree(arguments));
    }

    private JsonNode call(String tool, JsonNode arguments) {
        ObjectNode request = MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0").put("id", 3).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        return server.handle(request).path("result");
    }

    private static JsonNode text(JsonNode result) throws IOException {
        assertFalse(result.path("isError").asBoolean(), result.toString());
        return MAPPER.readTree(result.path("content").path(0).path("text").asText());
    }

    private static BufferedImage image(JsonNode result) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(
                result.path("content").path(1).path("data").asText())));
    }

    private static void assertRefused(JsonNode result, String code, String mentions) {
        String said = result.path("content").path(0).path("text").asText();
        assertTrue(result.path("isError").asBoolean(), said);
        assertTrue(said.startsWith(code + ":"), said);
        assertTrue(said.contains(mentions), said);
    }
}
