package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.client.capture.Capture;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ControlServerTest {

    private static final String TOKEN = "correct-token";
    private static final Path OUT = Path.of("shots").toAbsolutePath();

    private final FakeGame game = new FakeGame();
    private ControlServer server;

    @BeforeEach
    void start() throws IOException {
        server = new ControlServer(new ControlSettings(0, TOKEN, OUT), game, Duration.ofMillis(300));
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void reportsTheStateWithEveryAgreedField() throws IOException {
        Response response = authorized("GET", "/state", "");
        assertEquals(200, response.status);
        assertEquals("{\"inWorld\":true,\"screen\":null,\"focused\":false,\"minimized\":false,"
                + "\"reloading\":false,\"terrainReady\":false,\"pointingAtBlock\":null,"
                + "\"frame\":42,\"renderer\":\"Test GPU\"}", response.body);
    }

    @Test
    void refusesAMissingOrWrongToken() throws IOException {
        assertEquals(401, send("GET", "/state", host(), "", "").status);
        assertEquals(401, send("GET", "/state", host(), "Authorization: Bearer wrong\r\n", "").status);
        assertEquals(401, send("GET", "/state", host(), "Authorization: Bearer \r\n", "").status);
        assertEquals(401, send("GET", "/state", host(), "Authorization: " + TOKEN + "\r\n", "").status);
    }

    @Test
    void refusesAnythingABrowserPageSends() throws IOException {
        Response response = send("GET", "/state", host(), bearer() + "Origin: http://127.0.0.1\r\n", "");
        assertEquals(403, response.status);
        assertEquals("origin_not_allowed", response.error());
    }

    @Test
    void refusesAHostThatIsNotThisPort() throws IOException {
        assertEquals(403, send("GET", "/state", "evil.example:" + server.port(), bearer(), "").status);
        assertEquals(403, send("GET", "/state", "127.0.0.1", bearer(), "").status);
        assertEquals(200, send("GET", "/state", "localhost:" + server.port(), bearer(), "").status);
    }

    @Test
    void doesNothingForARefusedRequest() throws IOException {
        send("POST", "/quit", host(), "", "");
        send("POST", "/capture?name=01-a", host(), "Authorization: Bearer wrong\r\n", "");
        assertEquals(1, game.quit.getCount());
        assertNull(game.requested);
    }

    @Test
    void writesACaptureUnderItsNameInTheOutputDirectory() throws IOException {
        game.capture = CompletableFuture.completedFuture(new Capture(OUT.resolve("01-a.png"), 7, 1280, 720));
        Response response = authorized("POST", "/capture?name=01-a", "");
        assertEquals(200, response.status);
        assertEquals(OUT.resolve("01-a.png"), game.requested);
        assertEquals(OUT.resolve("01-a.png").toString(), response.json().get("file").getAsString());
        assertEquals(7, response.json().get("frame").getAsLong());
        assertEquals(1280, response.json().get("width").getAsInt());
        assertEquals(720, response.json().get("height").getAsInt());
    }

    @Test
    void refusesACaptureNameThatCouldLeaveTheDirectory() throws IOException {
        for (String name : new String[] {"..%2Fescape", "a%5Cb", "C:evil", "", ".hidden", "a/b"}) {
            assertEquals(400, authorized("POST", "/capture?name=" + name, "").status, name);
        }
        assertEquals(400, authorized("POST", "/capture", "").status);
        assertNull(game.requested);
    }

    @Test
    void namesTheReasonACaptureWasRefused() throws IOException {
        game.capture = CompletableFuture.failedFuture(Refusal.conflict("not_rendering", "minimized"));
        Response response = authorized("POST", "/capture?name=01-a", "");
        assertEquals(409, response.status);
        assertEquals("not_rendering", response.error());
    }

    @Test
    void cancelsACaptureThatTakesTooLong() throws IOException {
        game.capture = new CompletableFuture<>();
        Response response = authorized("POST", "/capture?name=01-a", "");
        assertEquals(409, response.status);
        assertEquals("timeout", response.error());
        String message = response.json().get("message").getAsString();
        assertTrue(message.endsWith("the game drew 1 frames and the terrain is still being drawn"), message);
        assertTrue(game.capture.isCancelled());
    }

    @Test
    void answersStateWhileACaptureIsWaiting() throws Exception {
        game.capture = new CompletableFuture<>();
        CompletableFuture<Response> waiting = CompletableFuture.supplyAsync(() -> {
            try {
                return authorized("POST", "/capture?name=01-a", "");
            } catch (IOException failure) {
                throw new IllegalStateException(failure);
            }
        });
        assertTrue(game.captureAsked.await(5, TimeUnit.SECONDS));
        assertEquals(200, authorized("GET", "/state", "").status);
        assertFalse(waiting.isDone());
        assertEquals(409, waiting.get(5, TimeUnit.SECONDS).status);
    }

    @Test
    void runsInputAndReportsHowItEnded() throws IOException {
        Response response = authorized("POST", "/input",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"ticks\":3}]}");
        assertEquals("{\"ticks\":3,\"screen\":\"Crafting\",\"mouseGrabbed\":false}", response.body);
        assertEquals(400, authorized("POST", "/input", "not json").status);
    }

    @Test
    void quitsOnlyAfterAnswering() throws Exception {
        assertEquals(200, authorized("POST", "/quit", "").status);
        assertTrue(game.quit.await(5, TimeUnit.SECONDS));
    }

    @Test
    void doesNotKnowOtherRoutes() throws IOException {
        assertEquals(404, authorized("GET", "/states", "").status);
        assertEquals(404, authorized("GET", "/quit", "").status);
        assertEquals(1, game.quit.getCount());
    }

    private String host() {
        return "127.0.0.1:" + server.port();
    }

    private static String bearer() {
        return "Authorization: Bearer " + TOKEN + "\r\n";
    }

    private Response authorized(String method, String target, String body) throws IOException {
        return send(method, target, host(), bearer(), body);
    }

    private Response send(String method, String target, String host, String headers, String body)
            throws IOException {
        try (Socket socket = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), server.port())) {
            socket.setSoTimeout(5000);
            byte[] content = body.getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write((method + " " + target + " HTTP/1.1\r\nHost: " + host + "\r\n"
                    + headers + "Connection: close\r\nContent-Length: " + content.length + "\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().write(content);
            socket.getOutputStream().flush();
            String answer = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int blank = answer.indexOf("\r\n\r\n");
            return new Response(Integer.parseInt(answer.split(" ")[1]), answer.substring(blank + 4));
        }
    }

    private record Response(int status, String body) {
        private JsonObject json() {
            return JsonParser.parseString(body).getAsJsonObject();
        }

        private String error() {
            return json().get("error").getAsString();
        }
    }

    private static final class FakeGame implements GameControl {
        private final AtomicLong frame = new AtomicLong(42);
        private final CountDownLatch quit = new CountDownLatch(1);
        private final CountDownLatch captureAsked = new CountDownLatch(1);
        private volatile CompletableFuture<Capture> capture;
        private volatile Path requested;

        @Override
        public GameState state() {
            return new GameState(true, null, false, false, false, false, null, frame.getAndIncrement(), "Test GPU");
        }

        @Override
        public CompletableFuture<Capture> capture(Path file) {
            requested = file;
            captureAsked.countDown();
            return capture;
        }

        @Override
        public CompletableFuture<InputOutcome> input(InputScript script) {
            return CompletableFuture.completedFuture(new InputOutcome(script.ticks(), "Crafting", false));
        }

        @Override
        public void quit() {
            quit.countDown();
        }
    }
}
