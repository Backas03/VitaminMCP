package moe.vitamin.minecraft.mcp.smoke;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class TransportTest {

    @TempDir
    Path directory;

    private StdinTransport stdin() throws IOException {
        return StdinTransport.start(List.of(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("java.class.path"), FakeServerProcess.class.getName()),
                directory, directory.resolve("server.log"), Duration.ofSeconds(60));
    }

    @Test
    void stdinRunsCommandsAndStopsTheServerItStarted() throws IOException {
        try (StdinTransport transport = stdin()) {
            assertDoesNotThrow(() -> transport.run(List.of("weather clear")));
        }
        assertTrue(Files.readString(directory.resolve("server.log")).contains("ran weather clear"));
    }

    @Test
    void stdinPollsUntilTheBlockIsThereAndTicksHavePassed() throws IOException {
        try (StdinTransport transport = stdin()) {
            transport.awaitBlock(-7, 196, 4, "minecraft:pink_concrete");
            transport.awaitTicks(2);
        }
        String log = Files.readString(directory.resolve("server.log"));
        assertEquals(2, log.split("Test failed", -1).length - 1);
        assertTrue(log.contains("The time is 3"), log);
    }

    @Test
    void stdinSaysWhereAPlayerIs() throws IOException {
        try (StdinTransport transport = stdin()) {
            assertTrue(transport.whereIs("Mover").contains("[-5.5d, 204.0d, 4.5d]"));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"Tinted", "Bare"})
    void stdinReadsAPositionTheServerPrintedInColour(String player) throws IOException {
        String plain = "MarkerClient has the following entity data: [0.5d, 201.0d, 0.5d]";
        try (StdinTransport transport = stdin()) {
            assertEquals(plain, transport.whereIs(player));
        }
        assertTrue(Files.readString(directory.resolve("server.log")).contains(plain + "\n"));
    }

    @Test
    void stdinRejectsACommandThatFoundNoPlayer() throws IOException {
        try (StdinTransport transport = stdin()) {
            SmokeException failure = assertThrows(SmokeException.class,
                    () -> transport.run(List.of("title @a title {}")));
            assertTrue(failure.getMessage().contains("No player was found"));
        }
    }

    @Test
    void agentSendsTheTokenAndAsksTheServerToConfirm() throws IOException {
        List<String> requests = new ArrayList<>();
        HttpServer server = agent(requests, "{\"matched\":true,\"dispatched\":true,\"output\":[]}");
        try (AgentTransport transport = new AgentTransport(server.getAddress().getPort(), "secret")) {
            transport.run(List.of("time set noon"));
            transport.awaitBlock(-7, 196, 4, "minecraft:pink_concrete");
        } finally {
            server.stop(0);
        }
        assertTrue(requests.get(0).startsWith("Bearer secret|"));
        assertTrue(requests.get(0).contains("\"name\":\"command_exec\""));
        assertTrue(requests.get(1).contains("\"material\":\"PINK_CONCRETE\""), requests.get(1));
    }

    @Test
    void agentRejectsARefusedCommand() throws IOException {
        HttpServer server = agent(new ArrayList<>(), "{\"dispatched\":false,\"reason\":\"unknown\"}");
        try (AgentTransport transport = new AgentTransport(server.getAddress().getPort(), "secret")) {
            assertThrows(SmokeException.class, () -> transport.run(List.of("nope")));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void agentRejectsAWaitThatTimedOut() throws IOException {
        HttpServer server = agent(new ArrayList<>(), "{\"matched\":false}");
        try (AgentTransport transport = new AgentTransport(server.getAddress().getPort(), "secret")) {
            assertThrows(SmokeException.class, () -> transport.awaitTicks(2));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void agentReadsTheTokenFromTheHandshakeOfItsPort() throws IOException {
        Path agents = Files.createDirectories(directory.resolve("agents"));
        Files.writeString(agents.resolve("25595.properties"), "mcp-port=25595\ntoken=abc\n");
        assertDoesNotThrow(() -> AgentTransport.fromHandshake(directory, 25595).close());
    }

    @Test
    void refusesTheForbiddenPortForTheAgent() {
        assertThrows(IllegalArgumentException.class, () -> new AgentTransport(25585, "secret"));
    }

    @Test
    void refusesTheForbiddenPortForTheClientControl() {
        assertThrows(IllegalArgumentException.class, () -> new ClientControl(25585, "secret"));
    }

    @Test
    void refusesTheForbiddenPortForTheGameServer() {
        assertThrows(IllegalArgumentException.class, () -> Guard.loopbackAddress("127.0.0.1:25585"));
    }

    @Test
    void theAgentIsInstalledOnItsOwnPortAndMayWrite() throws IOException {
        Path jar = Files.writeString(directory.resolve("agent.jar"), "jar");
        Path server = directory.resolve("server");
        ServerDirectory.installAgent(server, jar, 25595, "abc", false);
        String config = Files.readString(server.resolve("plugins/VitaminMCP/config.yml"));
        assertTrue(config.contains("port: 25595") && config.contains("read-only: false"), config);
        assertTrue(Files.exists(server.resolve("plugins/VitaminMCP.jar")));
        assertThrows(IllegalArgumentException.class,
                () -> ServerDirectory.installAgent(server, jar, 25585, "abc", false));
    }

    @Test
    void aReadOnlyAgentIsToldSoInItsConfiguration() throws IOException {
        Path jar = Files.writeString(directory.resolve("agent.jar"), "jar");
        ServerDirectory.installAgent(directory, jar, 25596, "abc", true);
        String config = Files.readString(directory.resolve("plugins/VitaminMCP/config.yml"));
        assertTrue(config.contains("read-only: true"), config);
    }

    @Test
    void velocityListensOnLoopbackAndStartsPlayersOnTheNamedBackend() throws IOException {
        ServerDirectory.velocity(directory, 25577, Map.of("a", 25565, "b", 25566), "a");
        String config = Files.readString(directory.resolve("velocity.toml"));
        assertTrue(config.contains("bind = \"127.0.0.1:25577\""), config);
        assertTrue(config.contains("a = \"127.0.0.1:25565\"") && config.contains("try = [\"a\"]"), config);
    }

    @Test
    void bungeecordListensOnLoopbackAndAlwaysStartsPlayersOnTheNamedBackend() throws IOException {
        ServerDirectory.bungeecord(directory, 25577, Map.of("a", 25565, "b", 25566), "a");
        String config = String.join("\n", Files.readAllLines(directory.resolve("config.yml"))) + "\n";
        assertTrue(config.contains("- host: 127.0.0.1:25577\n"), config);
        assertTrue(config.contains("  a:\n    address: 127.0.0.1:25565\n")
                && config.contains("  b:\n    address: 127.0.0.1:25566\n"), config);
        assertTrue(config.contains("  force_default_server: true\n") && config.contains("  priorities:\n  - a\n"),
                config);
        assertTrue(config.startsWith("online_mode: false\n"), config);
    }

    @Test
    void waitsForTheReadyLineOfAnotherConsoleAndStopsItWithItsOwnCommand() throws IOException {
        Path log = directory.resolve("bungeecord.log");
        StdinTransport.start(List.of(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp", System.getProperty("java.class.path"), FakeServerProcess.class.getName(), "bungeecord"),
                directory, log, Duration.ofSeconds(60), Map.of(), StdinTransport.Console.BUNGEECORD).close();
        assertEquals("Listening on /127.0.0.1:25577\nClosing listener\n", Files.readString(log));
    }

    @Test
    void aPackServerCarriesItsExtraProperties() throws IOException {
        ServerDirectory.prepare(directory, "127.0.0.1:25565", true, List.of("require-resource-pack=true"));
        assertTrue(Files.readString(directory.resolve("server.properties")).contains("require-resource-pack=true"));
    }

    @Test
    void refusesAServerThatIsNotLoopback() {
        assertThrows(IllegalArgumentException.class, () -> Guard.loopbackAddress("192.0.2.1:25565"));
    }

    @Test
    void refusesToStartAServerWhoseEulaWasNotAccepted() {
        assertThrows(SmokeException.class,
                () -> ServerDirectory.prepare(directory, "127.0.0.1:25565", false));
        assertTrue(Files.notExists(directory.resolve("eula.txt")));
    }

    @Test
    void acceptsTheEulaOnlyWhenAsked() throws IOException {
        ServerDirectory.prepare(directory, "127.0.0.1:25565", true);
        assertEquals("eula=true\n", Files.readString(directory.resolve("eula.txt")));
        assertTrue(Files.readString(directory.resolve("server.properties")).contains("server-ip=127.0.0.1"));
    }

    private static HttpServer agent(List<String> requests, String payload) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/mcp", exchange -> {
            requests.add(exchange.getRequestHeaders().getFirst("Authorization") + "|"
                    + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = Json.write(Map.of("jsonrpc", "2.0", "id", 1, "result", Map.of(
                    "content", List.of(Map.of("type", "text", "text", payload))))).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }
}
