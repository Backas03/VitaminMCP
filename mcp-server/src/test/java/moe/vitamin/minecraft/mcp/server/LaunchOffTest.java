package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(120)
class LaunchOffTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SWITCH = "VITAMINMCP_CLIENT_LAUNCH";
    private static final Pattern READY =
            Pattern.compile("ready on (http://127\\.0\\.0\\.1:\\d+/mcp)");

    @TempDir
    Path home;

    private String realHome;

    @BeforeEach
    void isolate() {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
    }

    @AfterEach
    void restore() {
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void everyAnswerIsAsItWasBeforeTheToolUnlessItIsSwitchedOn() throws IOException {
        for (String setting : new String[] {null, "", "false", "1", "yes", "TRUE", " true"}) {
            VitaminMcpServer server = VitaminMcpServer.stdio(
                    name -> SWITCH.equals(name) ? setting : "true");
            try {
                ArrayNode answers = MAPPER.createArrayNode();
                read("requests").forEach(request -> answers.add(server.handle(request)));
                assertEquals(read("answers"), answers, setting);
            } finally {
                server.close();
            }
        }
    }

    @Test
    void switchedOnItIsOneMoreToolAndNothingElseChanges() throws IOException {
        VitaminMcpServer server = VitaminMcpServer.stdio(Map.of(SWITCH, "true")::get);
        try {
            JsonNode requests = read("requests");
            JsonNode before = read("answers");
            for (int i = 0; i < requests.size(); i++) {
                JsonNode answer = server.handle(requests.get(i));
                if (requests.get(i).toString().contains("client_launch")) {
                    continue;
                }
                if ("tools/list".equals(requests.get(i).path("method").asText())) {
                    ArrayNode tools = (ArrayNode) answer.path("result").path("tools");
                    assertEquals("client_act", tools.get(7).path("name").asText());
                    assertEquals("client_launch", tools.remove(8).path("name").asText());
                }
                assertEquals(before.get(i), answer);
            }
        } finally {
            server.close();
        }
    }

    @Test
    void theSharedServerNeverHasIt() throws Exception {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home, "-cp", System.getProperty("java.class.path"),
                VitaminMcpServer.class.getName(), "--http", "0");
        builder.environment().remove("VITAMINMCP_HOME");
        builder.environment().putAll(Map.of(SWITCH, "true", "VITAMINMCP_CLIENT_TOOLS", "true",
                "VITAMINMCP_CLIENT_LAUNCHER", home.resolve("MultiMC.exe").toString()));
        Process process = builder.redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        try (BufferedReader said = new BufferedReader(new InputStreamReader(
                        process.getErrorStream(), StandardCharsets.UTF_8));
                HttpClient http = HttpClient.newHttpClient()) {
            URI endpoint = null;
            while (endpoint == null) {
                String line = said.readLine();
                assertNotNull(line, "the server ended");
                Matcher ready = READY.matcher(line);
                endpoint = ready.find() ? URI.create(ready.group(1)) : null;
            }
            String session = null;
            JsonNode requests = read("requests");
            ArrayNode answers = MAPPER.createArrayNode();
            for (JsonNode request : requests) {
                HttpRequest.Builder post = HttpRequest.newBuilder(endpoint)
                        .POST(HttpRequest.BodyPublishers.ofString(request.toString()));
                if (session != null) {
                    post.header(VitaminMcpHttpServer.SESSION_HEADER, session);
                }
                HttpResponse<String> response =
                        http.send(post.build(), HttpResponse.BodyHandlers.ofString());
                if (session == null) {
                    session = response.headers()
                            .firstValue(VitaminMcpHttpServer.SESSION_HEADER).orElseThrow();
                }
                answers.add(MAPPER.readTree(response.body()));
            }
            assertEquals(read("answers"), answers);
        } finally {
            process.destroyForcibly();
        }
    }

    private static JsonNode read(String name) throws IOException {
        return MAPPER.readTree(
                LaunchOffTest.class.getResourceAsStream("/pre-launch/" + name + ".json"));
    }
}
