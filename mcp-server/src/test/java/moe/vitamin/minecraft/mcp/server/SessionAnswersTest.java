package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionAnswersTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ToIntFunction<JsonNode> THIS_PLUGIN =
            arguments -> Math.min(40, arguments.path("recentLimit").asInt(10));
    private static final ToIntFunction<JsonNode> OLDER_PLUGIN = arguments -> 40;

    @TempDir
    Path home;

    private final List<JsonNode> waits = Collections.synchronizedList(new ArrayList<>());
    private volatile ToIntFunction<JsonNode> recent = THIS_PLUGIN;
    private volatile boolean matched;
    private volatile List<String> definitions = List.of();
    private volatile List<String> plugins = List.of();
    private String realHome;
    private HttpServer agent;
    private SessionTools tools;

    @BeforeEach
    void start() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        agent = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        agent.createContext("/mcp", exchange -> {
            JsonNode request = MAPPER.readTree(exchange.getRequestBody());
            ObjectNode response = MAPPER.createObjectNode().put("jsonrpc", "2.0").put("id", 1);
            ObjectNode result = response.putObject("result");
            if ("tools/list".equals(request.path("method").asText())) {
                definitions.forEach(result.putArray("tools")::add);
            } else {
                JsonNode params = request.path("params");
                result.putArray("content").addObject().put("type", "text").put("text",
                        ("wait_for".equals(params.path("name").asText())
                                ? waited(params.path("arguments")) : serverInfo()).toString());
            }
            byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        agent.start();
        tools = new SessionTools(true, () -> home.resolve("no-runner"));
    }

    @AfterEach
    void stop() {
        if (realHome != null) {
            tools.close();
            agent.stop(0);
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void aTimeoutCarriesAsMuchAsWasAskedForWithThisPluginAndAnOlderOne() {
        startSession("");
        Map<String, Integer> asked = Map.of("", 10, ",\"recentLimit\":0", 0,
                ",\"recentLimit\":\"3\"", 3, ",\"recentLimit\":40", 40, ",\"recentLimit\":99", 40);

        for (ToIntFunction<JsonNode> plugin : List.of(THIS_PLUGIN, OLDER_PLUGIN)) {
            recent = plugin;
            asked.forEach((argument, expected) -> {
                JsonNode answer = waitFor("\"condition\":\"player_online\"" + argument);

                assertEquals(newest(expected), texts(answer.path("recentEvents")), argument);
                assertEquals(newest(expected), texts(answer.path("recentLogs")), argument);
            });
        }
    }

    @Test
    void aNegativeLimitIsRefusedBeforeAnythingIsWaitedFor() {
        startSession("");

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> waitFor("\"condition\":\"player_online\",\"recentLimit\":-1"));

        assertEquals("recentLimit must not be negative.", refused.getMessage());
        assertEquals(List.of(), waits);
    }

    @Test
    void aTimeoutSaysHowToGoOnWaitingWhereTheSameCallDoesThat() {
        startSession("");
        String again = "Make the same call again to go on waiting";
        String fresh = again + "; only what happens during that call counts.";

        assertEquals(again + ".", note("\"condition\":\"player_online\",\"name\":\"Backas\""));
        assertEquals(again + ".", note("\"condition\":\"event\",\"sinceSequence\":41"));
        assertEquals(fresh, note("\"condition\":\"event\""));
        assertEquals(fresh, note("\"condition\":\"log_matches\",\"pattern\":\"Done\""));
        assertEquals("", note("\"condition\":\"ticks\",\"count\":5000"));

        matched = true;
        JsonNode answer = waitFor("\"condition\":\"player_online\"");
        assertTrue(answer.path("matched").asBoolean());
        assertFalse(answer.has("note"), answer.toString());
    }

    @Test
    void withoutBriefTheAnswerIsByteForByteAsBefore() throws IOException {
        SessionTools shared = new SessionTools(false, () -> home.resolve("no-runner"));
        try {
            JsonNode before = MAPPER.readTree(
                    getClass().getResourceAsStream("/pre-client/session-start.json"));

            for (String more : List.of("", ",\"brief\":false")) {
                ObjectNode started = (ObjectNode) startSession(shared, more);
                ((ObjectNode) started.path("bots")).put("reason", "<reason>");

                assertEquals(before.toString(), started.toString());
            }
        } finally {
            shared.close();
        }
    }

    @Test
    void briefLeavesOutThePluginsAndTheDefinitionsAndSaysWhereTheyAre() {
        definitions = List.of("server_info", "wait_for");
        plugins = List.of("Essentials", "VitaminMCP");

        for (String brief : List.of("true", "\"true\"")) {
            JsonNode started = startSession(",\"brief\":" + brief);

            assertEquals(List.of("session", "connected", "resolvedFrom", "bots",
                    "minecraftProtocol", "server", "note", "sessions", "clients"),
                    fields(started));
            assertEquals(json("{\"readOnly\":true,\"version\":\"1.21.8 (MC: 1.21.8)\","
                    + "\"onlinePlayers\":3,\"tps\":[19.9],\"pluginCount\":2}"),
                    started.path("server"));
            assertEquals("Left out: the plugins, which server_info lists, and agentTools, which "
                    + "session_start gives without 'brief'.", started.path("note").asText());
        }
        assertEquals(2, startSession("").path("server").path("plugins").size());
    }

    @Test
    void changedDefinitionsAreAnnouncedUntilTheyHaveBeenGiven() {
        definitions = List.of("server_info");
        assertFalse(startSession(",\"brief\":true").has("agentToolsChanged"));
        assertFalse(startSession("").has("agentToolsChanged"));
        assertFalse(startSession("").has("agentToolsChanged"));

        definitions = List.of("server_info", "command_exec");
        assertTrue(startSession(",\"brief\":true").path("agentToolsChanged").asBoolean());
        assertTrue(startSession(",\"brief\":true").path("agentToolsChanged").asBoolean());
        assertFalse(startSession(",\"session\":\"other\"").has("agentToolsChanged"));

        JsonNode full = startSession("");
        assertTrue(full.path("agentToolsChanged").asBoolean());
        assertEquals(definitions, texts(full.path("agentTools")));

        tools.call("session_reset", json("{\"session\":\"lobby\",\"close\":true}"));
        assertFalse(startSession(",\"brief\":true").has("agentToolsChanged"));
        assertFalse(startSession("").has("agentToolsChanged"));
    }

    private String note(String arguments) {
        return waitFor(arguments).path("note").asText();
    }

    private JsonNode waitFor(String arguments) {
        return tools.call("wait_for", json("{" + arguments + "}"));
    }

    private JsonNode startSession(String more) {
        return startSession(tools, more);
    }

    private JsonNode startSession(SessionTools on, String more) {
        return on.call("session_start", json("{\"session\":\"lobby\",\"host\":\"127.0.0.1\","
                + "\"port\":25565,\"mcpPort\":" + agent.getAddress().getPort()
                + ",\"token\":\"agent-token\"" + more + "}"));
    }

    private ObjectNode waited(JsonNode arguments) {
        waits.add(arguments);
        ObjectNode answer = MAPPER.createObjectNode().put("matched", matched);
        int count = matched ? 0 : recent.applyAsInt(arguments);
        for (String list : List.of("recentEvents", "recentLogs")) {
            newest(count).forEach(answer.putArray(list)::add);
        }
        return answer;
    }

    private static List<String> newest(int count) {
        return IntStream.range(40 - count, 40).mapToObj(i -> "record " + i).toList();
    }

    private static List<String> texts(JsonNode list) {
        return StreamSupport.stream(list.spliterator(), false).map(JsonNode::asText).toList();
    }

    private ObjectNode serverInfo() {
        ObjectNode info = MAPPER.createObjectNode().put("readOnly", true)
                .put("version", "1.21.8 (MC: 1.21.8)");
        if (!plugins.isEmpty()) {
            info.put("onlinePlayers", 3);
            info.putArray("tps").add(19.9);
            plugins.forEach(info.putArray("plugins")::add);
        }
        return info;
    }

    private static List<String> fields(JsonNode answer) {
        List<String> names = new ArrayList<>();
        answer.fieldNames().forEachRemaining(names::add);
        return names;
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
