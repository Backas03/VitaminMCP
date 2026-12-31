package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Color;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.testkit.ClientActions;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ControlStopTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int PATIENCE = 30;
    private static final String JUMP = "{\"action\":\"jump\"}";
    private static final String CLIENT_JUMP = "{\"action\":\"jump\",\"client\":\"paired\"}";

    @TempDir
    Path home;

    private final List<AutoCloseable> open = new ArrayList<>();
    private final CountDownLatch acting = new CountDownLatch(1);
    private String realHome;
    private StandInMod mod;
    private StandInAgent agent;

    @BeforeEach
    void isolate() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        mod = new StandInMod(StandInMod.FIRST);
        mod.hello.put("control", true);
        mod.during = path -> {
            if (path.equals(ClientWire.ACT)) {
                acting.countDown();
            }
        };
        open.add(mod);
        agent = new StandInAgent();
        open.add(agent);
    }

    @AfterEach
    void stop() throws Exception {
        for (int i = open.size() - 1; i >= 0; i--) {
            open.get(i).close();
        }
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void cancellingARunningActGivesTheControlsBackBeforeTheNextToolRuns() throws Exception {
        mod.actsUntilStopped = true;
        List<Integer> releasedBefore = new ArrayList<>();
        agent.during = tool -> {
            if (tool.equals("command_exec")) {
                releasedBefore.add(releases().size());
            }
        };
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        assertEquals(1, stdio.next().path("id").asInt());

        stdio.send(act(2, JUMP));
        await(acting);
        stdio.send(command(3, "say hi"));
        stdio.send(cancel(2));

        JsonNode next = stdio.next();
        assertEquals(3, next.path("id").asInt(), next.toString());
        assertEquals(List.of(1), releasedBefore);
        assertEquals(1, acts().size());
        assertEquals(List.of(released(acts().get(0))), releases());
        assertEquals(List.of(), stdio.rest());
    }

    @Test
    void whatIsCancelledBeforeItsTurnIsNeitherRunNorAnswered() throws Exception {
        mod.actsUntilStopped = true;
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        stdio.next();

        stdio.send(act(2, JUMP));
        await(acting);
        stdio.send(command(3, "first"));
        stdio.send(act(4, JUMP));
        stdio.send(command(5, "second"));
        stdio.send(cancel(3));
        stdio.send(cancel(4));
        stdio.send(cancel(2));

        assertEquals(5, stdio.next().path("id").asInt());
        assertEquals(List.of("command_exec {\"command\":\"second\"}"), commands());
        assertEquals(1, acts().size());
        assertEquals(List.of(), stdio.rest());
    }

    @Test
    void cancellingWhatHasEndedOrWasNeverAskedChangesNothing() throws Exception {
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        stdio.send(act(2, JUMP));
        stdio.next();
        assertFalse(stdio.next().path("result").path("isError").asBoolean(true));

        stdio.send(cancel(2));
        stdio.send(cancel(99));
        stdio.send("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\"}");
        stdio.send(act(3, JUMP));

        JsonNode after = stdio.next();
        assertEquals(3, after.path("id").asInt());
        assertFalse(after.path("result").path("isError").asBoolean(true), after.toString());
        assertEquals(2, acts().size());
        assertEquals(List.of(), releases());
        assertEquals(List.of(), stdio.rest());
    }

    @Test
    void aCancelThatComesBeforeTheActKeepsItFromBeingSent() throws Exception {
        for (String moment : List.of("state_query", "wait_for", "server_info")) {
            VitaminMcpServer server = server();
            server.handle(start(1));
            agent.during = tool -> {
                if (tool.equals(moment)) {
                    server.handle(cancel(2));
                }
            };

            assertNull(server.handle(act(2, JUMP)), moment);
            assertNull(server.handle(scenario(2, CLIENT_JUMP, CLIENT_JUMP)), moment);

            assertEquals(List.of(), mod.asked(ClientWire.ACT), moment);
            agent.during = tool -> { };
        }
    }

    @Test
    void aCancelThatOvertakesTheActOnItsWayStillStopsIt() throws Exception {
        VitaminMcpServer server = server();
        server.handle(start(1));
        mod.during = path -> {
            if (path.equals(ClientWire.ACT)) {
                server.handle(cancel(2));
                mod.released.acquireUninterruptibly();
            }
        };

        assertNull(server.handle(act(2, JUMP)));

        assertEquals(1, acts().size());
        assertEquals(List.of(released(acts().get(0))), releases());
        assertEquals(409, mod.actStatuses.poll(PATIENCE, TimeUnit.SECONDS));
    }

    @Test
    void aCancelledScenarioStopsAtItsNextStep() throws Exception {
        VitaminMcpServer server = server();
        server.handle(start(1));
        mod.during = path -> {
            if (path.equals(ClientWire.ACT)) {
                server.handle(cancel(2));
            }
        };
        assertNull(server.handle(scenario(2, CLIENT_JUMP,
                "{\"action\":\"console\",\"command\":\"never\"}", CLIENT_JUMP)));
        assertEquals(1, acts().size());
        assertEquals(1, releases().size());
        assertEquals(List.of(), mod.asked(ClientWire.SCREENSHOT));

        agent.during = tool -> {
            if (tool.equals("command_exec")) {
                server.handle(cancel(3));
            }
        };
        assertNull(server.handle(scenario(3, "{\"action\":\"console\",\"command\":\"once\"}",
                "{\"action\":\"console\",\"command\":\"never\"}")));
        assertEquals(List.of("command_exec {\"command\":\"once\"}"), commands());
    }

    @Test
    void aGameThatDoesNotLetGoHoldsUpTheNextToolOnlyShortly() throws Exception {
        mod.actIsSilent = true;
        VitaminMcpServer server = server();
        server.handle(start(1));
        CompletableFuture<ObjectNode> act =
                CompletableFuture.supplyAsync(() -> server.handle(act(2, JUMP)));
        await(acting);

        server.handle(cancel(2));

        assertNull(act.get(PATIENCE, TimeUnit.SECONDS));
        assertEquals(1, releases().size());
    }

    @Test
    void theEndOfTheInputStopsOnlyWhatControlsAClient() throws Exception {
        mod.actsUntilStopped = true;
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        stdio.next();
        stdio.send(act(2, JUMP));
        await(acting);
        stdio.send(command(3, "first"));
        stdio.send(act(4, JUMP));
        stdio.send(scenario(5, CLIENT_JUMP));
        stdio.send(MAPPER.createObjectNode().put("jsonrpc", "2.0").put("id", 6)
                .put("method", "tools/call").set("params", MAPPER.createObjectNode()
                        .put("name", "bot_run_scenario").set("arguments", MAPPER.createObjectNode()
                                .set("scenario", MAPPER.readTree("[{\"action\":\"console\","
                                        + "\"command\":\"never\"}," + CLIENT_JUMP + "]"))))
                .toString());
        stdio.send(scenario(7, "{\"action\":\"console\",\"command\":\"second\"}"));

        List<Integer> answered = stdio.rest().stream().map(line -> line.path("id").asInt())
                .toList();

        assertEquals(List.of(3, 7), answered);
        assertEquals(List.of("command_exec {\"command\":\"first\"}",
                "command_exec {\"command\":\"second\"}"), commands());
        assertEquals(1, acts().size());
        assertEquals(List.of(released(acts().get(0))), releases());
    }

    @Test
    void theEndOfTheInputStopsAVideoThatIsBeingMade() throws Exception {
        mod.filming(64, 64, 100, Film.of(64, 64, 100, Color.RED));
        mod.framesSent = 10;
        mod.silent = Set.of(ClientWire.RECORD_FRAMES);
        CountDownLatch reading = new CountDownLatch(1);
        mod.during = path -> {
            if (path.equals(ClientWire.RECORD_FRAMES)) {
                reading.countDown();
            }
        };
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        stdio.send(record(2, "record_start"));
        stdio.send(record(3, "record_stop"));
        assertEquals(1, stdio.next().path("id").asInt());
        assertFalse(stdio.next().path("result").path("isError").asBoolean(true));
        await(reading);
        stdio.send(record(4, "record_start"));
        stdio.send(command(5, "last"));

        assertEquals(List.of(5),
                stdio.rest().stream().map(line -> line.path("id").asInt()).toList());
        assertEquals(List.of("POST", "DELETE", "GET", "DELETE"), mod.asked(ClientWire.RECORD).stream()
                .map(asked -> asked.substring(0, asked.indexOf(' '))).toList());
    }

    @Test
    void theEndOfTheInputEndsARecordingThatNobodyCouldFetchAnyMore() throws Exception {
        mod.filming(320, 180, 1_000, Film.of(320, 180, 200, Color.RED));
        Stdio stdio = new Stdio();
        stdio.send(start(1));
        stdio.send(record(2, "record_start"));
        assertEquals(1, stdio.next().path("id").asInt());
        assertFalse(stdio.next().path("result").path("isError").asBoolean(true));
        assertTrue(mod.recordingRuns);

        stdio.rest();

        assertFalse(mod.recordingRuns);
    }

    @Test
    void theShutdownHookGivesTheControlsBack() throws Exception {
        mod.actsUntilStopped = true;
        try (ServerSocket ending = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            ProcessBuilder builder = new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Duser.home=" + home, "-cp", System.getProperty("java.class.path"),
                    ExitsOnDemand.class.getName(), String.valueOf(ending.getLocalPort()));
            builder.environment().remove("VITAMINMCP_HOME");
            builder.environment().put("VITAMINMCP_RUNNER_JAR",
                    Files.createFile(home.resolve("no-bot-runner")).toString());
            Process process = builder.redirectError(ProcessBuilder.Redirect.INHERIT).start();
            try (Socket child = ending.accept();
                    BufferedReader answers = new BufferedReader(new InputStreamReader(
                            process.getInputStream(), StandardCharsets.UTF_8))) {
                OutputStream input = process.getOutputStream();
                input.write((start(1) + "\n").getBytes(StandardCharsets.UTF_8));
                input.flush();
                assertTrue(answers.readLine().contains("\"id\":1"));
                input.write((act(2, JUMP) + "\n").getBytes(StandardCharsets.UTF_8));
                input.flush();
                await(acting);
                assertEquals(List.of(), releases());

                child.getOutputStream().write(1);

                assertTrue(process.waitFor(PATIENCE, TimeUnit.SECONDS));
                assertEquals(List.of(released(acts().get(0))), releases());
            } finally {
                process.destroyForcibly();
            }
        }
    }

    @Test
    void nothingIsPressedOnceControlHasStopped() throws Exception {
        ClientLink link = new ClientLink();
        open.add(link);
        ClientLink.Client client = link.discover(Duration.ofSeconds(PATIENCE)).clients().get(0);
        ClientActions.Plan jump = ClientActions.all(MAPPER.readTree("[" + JUMP + "]"), null);
        ClientControl control = new ClientControl(link);
        try (ClientControl.Hold held = control.open(new Call());
                ClientControl.Hold unused = control.open(new Call())) {
            held.act(client, jump, 60_000);
            assertEquals(List.of(), releases());

            control.stop().join();

            assertEquals(List.of(released(acts().get(0))), releases());
            assertCancelled(() -> held.act(client, jump, 60_000));
            assertCancelled(() -> unused.act(client, jump, 60_000));
        }
        try (ClientControl.Hold late = control.open(new Call())) {
            assertCancelled(() -> late.act(client, jump, 0));
        }
        assertEquals(1, acts().size());
        assertEquals(1, releases().size());
    }

    @Test
    void controlsThatWereHeldAsLongAsTheyMayBeAreNotTakenForStillHeld() throws Exception {
        ClientLink link = new ClientLink();
        open.add(link);
        ClientLink.Client client = link.discover(Duration.ofSeconds(PATIENCE)).clients().get(0);
        ClientActions.Plan jump = ClientActions.all(MAPPER.readTree("[" + JUMP + "]"), null);
        AtomicLong now = new AtomicLong(-7);
        ClientControl control = new ClientControl(link, now::get);
        try (ClientControl.Hold held = control.open(new Call())) {
            held.act(client, jump, 60_000);
            now.addAndGet(TimeUnit.SECONDS.toNanos(59));
            held.requireStillHeld();
            now.incrementAndGet();
            assertTrue(assertThrows(IllegalStateException.class, held::requireStillHeld)
                    .getMessage().startsWith("cancelled: the checks after the wait took so long"));
            held.act(client, jump, 60_000);
            held.requireStillHeld();
        }
    }

    @Test
    void overHttpToolsOfOneSessionStillRunOneAtATime() throws Exception {
        CountDownLatch proceed = new CountDownLatch(1);
        CountDownLatch commanded = new CountDownLatch(1);
        mod.during = path -> {
            if (path.equals(ClientWire.ACT)) {
                acting.countDown();
                await(proceed);
            }
        };
        agent.during = tool -> {
            if (tool.equals("command_exec")) {
                commanded.countDown();
            }
        };
        try (Http http = new Http()) {
            String session = http.initialize();
            http.post(start(1), session).join();
            CompletableFuture<HttpResponse<String>> act = http.post(act(2, JUMP), session);
            await(acting);
            CompletableFuture<HttpResponse<String>> command =
                    http.post(command(3, "say hi"), session);

            boolean overtook = commanded.await(1, TimeUnit.SECONDS);
            proceed.countDown();

            assertFalse(overtook);
            for (CompletableFuture<HttpResponse<String>> answer : List.of(act, command)) {
                String body = answer.get(PATIENCE, TimeUnit.SECONDS).body();
                assertFalse(json(body).path("result").path("isError").asBoolean(true), body);
            }
            assertEquals(1, acts().size());
            assertEquals(List.of("command_exec {\"command\":\"say hi\"}"), commands());
        }
    }

    @Test
    void onlyTheConnectionThatAskedCancelsOverHttp() throws Exception {
        CountDownLatch proceed = new CountDownLatch(1);
        mod.during = path -> {
            if (path.equals(ClientWire.ACT)) {
                acting.countDown();
                await(proceed);
            }
        };
        try (Http http = new Http()) {
            String mine = http.initialize();
            String theirs = http.initialize();
            http.post(start(1), mine).join();
            CompletableFuture<HttpResponse<String>> act = http.post(act(2, JUMP), mine);
            await(acting);

            HttpResponse<String> cancelled = http.post(cancel(2), theirs).join();
            assertEquals(202, cancelled.statusCode());
            proceed.countDown();

            assertEquals(200, act.get(PATIENCE, TimeUnit.SECONDS).statusCode());
            assertFalse(MAPPER.readTree(act.join().body()).path("result").path("isError")
                    .asBoolean(true), act.join().body());
            assertEquals(List.of(), releases());
        }
    }

    @Test
    void aCancelledHttpRequestEndsWithoutAnAnswer() throws Exception {
        mod.actsUntilStopped = true;
        try (Http http = new Http()) {
            String session = http.initialize();
            http.post(start(1), session).join();
            CompletableFuture<HttpResponse<String>> act = http.post(act(2, JUMP), session);
            await(acting);

            assertEquals(202, http.post(cancel(2), session).join().statusCode());

            HttpResponse<String> ended = act.get(PATIENCE, TimeUnit.SECONDS);
            assertEquals(202, ended.statusCode());
            assertEquals("", ended.body());
            assertEquals(1, releases().size());
        }
    }

    @Test
    void deletingAnHttpSessionGivesTheControlsBackFirst() throws Exception {
        mod.actsUntilStopped = true;
        try (Http http = new Http()) {
            String session = http.initialize();
            http.post(start(1), session).join();
            CompletableFuture<HttpResponse<String>> act = http.post(act(2, JUMP), session);
            await(acting);

            assertEquals(204, http.delete(session).statusCode());

            assertEquals(List.of(released(acts().get(0))), releases());
            assertEquals(202, act.get(PATIENCE, TimeUnit.SECONDS).statusCode());
        }
    }

    @Test
    void stoppingTheHttpServerEndsTheRecordingsOfItsClients() throws Exception {
        mod.filming(320, 180, 1_000, Film.of(320, 180, 200, Color.RED));
        for (int time = 1; time <= 5; time++) {
            try (Http http = new Http()) {
                String session = http.initialize();
                http.post(start(1), session).join();
                assertTrue(http.post(record(2, "record_start"), session).join().body()
                        .contains("\\\"recording\\\":true"));
                assertTrue(mod.recordingRuns);

                http.server.close();

                assertFalse(mod.recordingRuns, "time " + time);
            }
        }
    }

    @Test
    void stoppingTheHttpServerGivesTheControlsBack() throws Exception {
        mod.actsUntilStopped = true;
        try (Http http = new Http()) {
            String session = http.initialize();
            http.post(start(1), session).join();
            http.post(act(2, JUMP), session);
            await(acting);

            http.server.close();

            assertEquals(List.of(released(acts().get(0))), releases());
        }
    }

    private static void assertCancelled(org.junit.jupiter.api.function.Executable act) {
        assertEquals("cancelled: The call was cancelled before the client was asked. Nothing was "
                + "pressed.", assertThrows(IllegalStateException.class, act).getMessage());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(PATIENCE, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private List<JsonNode> acts() {
        return mod.asked(ClientWire.ACT).stream().filter(asked -> asked.startsWith("POST "))
                .map(asked -> json(asked.substring("POST /v1/act ".length()))).toList();
    }

    private List<String> releases() {
        return mod.asked(ClientWire.ACT).stream()
                .filter(asked -> asked.startsWith("DELETE ")).toList();
    }

    private static String released(JsonNode act) {
        return "DELETE /v1/act {\"holder\":\"" + act.path("holder").asText() + "\"}";
    }

    private List<String> commands() {
        synchronized (agent.calls) {
            return agent.calls.stream().filter(call -> call.startsWith("command_exec")).toList();
        }
    }

    private static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (IOException e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    private VitaminMcpServer server() {
        VitaminMcpServer server = new VitaminMcpServer(true, () -> home.resolve("no-runner"));
        open.add(server::close);
        return server;
    }

    private String start(int id) {
        return call(id, "session_start", MAPPER.createObjectNode()
                .put("session", "lobby").put("host", "127.0.0.1").put("port", 25565)
                .put("mcpPort", agent.port()).put("token", "agent-token"));
    }

    private static String act(int id, String step) {
        return call(id, "client_act",
                MAPPER.createObjectNode().set("steps", json("[" + step + "]")));
    }

    private static String record(int id, String what) {
        return call(id, "client_inspect", MAPPER.createObjectNode().put("what", what));
    }

    private static String scenario(int id, String... steps) {
        return call(id, "bot_run_scenario", MAPPER.createObjectNode()
                .put("scenario", "[" + String.join(",", steps) + "]"));
    }

    private static String command(int id, String command) {
        return call(id, "command_exec", MAPPER.createObjectNode().put("command", command));
    }

    private static String call(int id, String tool, JsonNode arguments) {
        ObjectNode request = MAPPER.createObjectNode();
        request.put("jsonrpc", "2.0").put("id", id).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        return request.toString();
    }

    private static String cancel(int id) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/cancelled\","
                + "\"params\":{\"requestId\":" + id + ",\"reason\":\"test\"}}";
    }

    private final class Stdio {

        private final BlockingQueue<byte[]> typed = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> lines = new LinkedBlockingQueue<>();
        private final CompletableFuture<Void> running;

        private Stdio() {
            VitaminMcpServer server = server();
            running = CompletableFuture.runAsync(() -> {
                try {
                    server.run(new Typed(typed), new Lines(lines));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
        }

        private void send(String line) {
            typed.add((line + "\n").getBytes(StandardCharsets.UTF_8));
        }

        private JsonNode next() throws InterruptedException {
            String line = lines.poll(PATIENCE, TimeUnit.SECONDS);
            assertTrue(line != null, "no answer");
            return json(line);
        }

        private List<JsonNode> rest() throws Exception {
            typed.add(new byte[0]);
            running.get(PATIENCE, TimeUnit.SECONDS);
            List<JsonNode> rest = new ArrayList<>();
            lines.forEach(line -> rest.add(json(line)));
            return rest;
        }
    }

    private static final class Typed extends InputStream {

        private final BlockingQueue<byte[]> typed;
        private byte[] chunk = new byte[0];
        private int next;

        private Typed(BlockingQueue<byte[]> typed) {
            this.typed = typed;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] into, int offset, int length) throws IOException {
            if (next == chunk.length) {
                try {
                    chunk = typed.take();
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                next = 0;
                if (chunk.length == 0) {
                    return -1;
                }
            }
            int count = Math.min(length, chunk.length - next);
            System.arraycopy(chunk, next, into, offset, count);
            next += count;
            return count;
        }
    }

    private static final class Lines extends OutputStream {

        private final BlockingQueue<String> lines;
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();

        private Lines(BlockingQueue<String> lines) {
            this.lines = lines;
        }

        @Override
        public synchronized void write(int written) {
            if (written == '\n') {
                lines.add(line.toString(StandardCharsets.UTF_8).strip());
                line.reset();
            } else {
                line.write(written);
            }
        }
    }

    private final class Http implements AutoCloseable {

        private final VitaminMcpHttpServer server = new VitaminMcpHttpServer(
                0, Duration.ofHours(1), System::nanoTime,
                () -> new VitaminMcpServer(true, () -> home.resolve("no-runner")));
        private final HttpClient client = HttpClient.newHttpClient();
        private final URI endpoint;

        private Http() throws IOException {
            server.start();
            endpoint = URI.create("http://127.0.0.1:" + server.port() + "/mcp");
        }

        private String initialize() {
            return post("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{}}",
                    null).join().headers().firstValue(VitaminMcpHttpServer.SESSION_HEADER)
                    .orElseThrow();
        }

        private CompletableFuture<HttpResponse<String>> post(String body, String session) {
            HttpRequest.Builder request = HttpRequest.newBuilder(endpoint)
                    .POST(HttpRequest.BodyPublishers.ofString(body));
            if (session != null) {
                request.header(VitaminMcpHttpServer.SESSION_HEADER, session);
            }
            return client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString());
        }

        private HttpResponse<String> delete(String session) throws Exception {
            return client.send(HttpRequest.newBuilder(endpoint)
                    .header(VitaminMcpHttpServer.SESSION_HEADER, session).DELETE().build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        @Override
        public void close() {
            server.close();
            client.shutdownNow();
        }
    }
}
