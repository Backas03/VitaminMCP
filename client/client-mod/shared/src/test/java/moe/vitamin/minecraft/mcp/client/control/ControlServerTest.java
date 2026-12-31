package moe.vitamin.minecraft.mcp.client.control;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.client.input.InputOutcome;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.client.record.Recorder;
import moe.vitamin.minecraft.mcp.contract.client.ActExpect;
import moe.vitamin.minecraft.mcp.contract.client.ActFailure;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ControlServerTest {

    private static final String TOKEN = "correct-token";
    private static final String RELEASE = "{\"holder\":\"f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20\"}";
    private static final Gson JSON = new Gson();

    private final FakeGame game = new FakeGame();
    private ControlServer server;

    @BeforeEach
    void start() throws IOException {
        restart(false);
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private void restart(boolean harness) throws IOException {
        if (server != null) {
            server.stop();
        }
        server = new ControlServer(TOKEN, harness, game, Duration.ofMillis(300));
        server.start();
    }

    @Test
    void saysHelloExactlyAsAgreed() throws IOException {
        for (String name : List.of("title", "configuration", "play", "disconnected", "not-allowed")) {
            JsonElement fixture = WireFixturesTest.read("hello-" + name + ".json");
            game.hello = JSON.fromJson(fixture, ClientHello.class);
            Response response = authorized("GET", ClientWire.HELLO, "");
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
        }
    }

    @Test
    void sendsAScreenshotExactlyAsAgreed() throws IOException {
        for (String name : List.of("settled", "unsettled", "disconnected", "slots")) {
            JsonElement fixture = WireFixturesTest.read("screenshot-" + name + ".json");
            game.screenshot = JSON.fromJson(fixture, Screenshot.class);
            Response response = authorized("POST", ClientWire.SCREENSHOT, "{\"timeoutMillis\":250}");
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
            assertEquals(new ScreenshotRequest(250, "none"), game.requested);
        }
    }

    @Test
    void passesOnTheWishForSlots() throws IOException {
        String body = WireFixturesTest.read("screenshot-slots-request.json").toString();
        assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, body).status);
        assertEquals(new ScreenshotRequest(10_000, "slots"), game.requested);
    }

    @Test
    void passesOnTheSizeToDraw() throws IOException {
        String body = WireFixturesTest.read("screenshot-resized-request.json").toString();
        assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, body).status);
        assertEquals(new ScreenshotRequest(10_000, "none", 1920, 1080, 2), game.requested);
        assertEquals(200, authorized("POST", ClientWire.SCREENSHOT,
                "{\"width\":3840,\"height\":2160,\"guiScale\":null}").status);
        assertEquals(new ScreenshotRequest(10_000, "none", 3840, 2160, null), game.requested);
        assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, "{\"guiScale\":0}").status);
        assertEquals(new ScreenshotRequest(10_000, "none", null, null, 0), game.requested);
    }

    @Test
    void describesTheScreenExactlyAsAgreed() throws IOException {
        for (String name : List.of("state-container", "state-disconnected", "state-window")) {
            JsonElement fixture = WireFixturesTest.read(name + ".json");
            game.looked = JSON.fromJson(fixture, ClientState.class);
            Response response = authorized("GET", ClientWire.STATE, "");
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
        }
        assertEquals(400, authorized("GET", ClientWire.STATE + "?slot=3", "").status);
    }

    @Test
    void tellsWhatFailedWithoutThePrivateParts() throws IOException {
        game.failure = new IllegalStateException("cannot read secret");
        Response response = authorized("GET", ClientWire.STATE, "");
        assertEquals(500, response.status);
        assertEquals("internal", response.error());
        assertEquals("The mod failed: java.lang.IllegalStateException: cannot read ~. The game log has the details.",
                response.json().get("message").getAsString());
    }

    @Test
    void reportsDiagnosticsExactlyAsAgreed() throws IOException {
        for (String name : List.of("diagnostics-broken-packs", "diagnostics-disconnected")) {
            JsonElement fixture = WireFixturesTest.read(name + ".json");
            game.diagnosed = JSON.fromJson(fixture, ClientDiagnostics.class);
            Response response = authorized("GET", ClientWire.DIAGNOSTICS, "");
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
            assertEquals(DiagnosticsQuery.latest(), game.asked);
        }
    }

    @Test
    void passesOnWhereToReadTheLogFrom() throws IOException {
        game.diagnosed = JSON.fromJson(
                WireFixturesTest.read("diagnostics-disconnected.json"), ClientDiagnostics.class);
        assertEquals(200, authorized("GET", ClientWire.DIAGNOSTICS + "?cursor=client-0b7f:42&limit=200", "").status);
        assertEquals(new DiagnosticsQuery(new ClientLogCursor("0b7f", 42), null, 200), game.asked);
        assertEquals(200, authorized("GET", ClientWire.DIAGNOSTICS + "?cursor=client-0b7f%3A42", "").status);
        assertEquals(new DiagnosticsQuery(new ClientLogCursor("0b7f", 42), null, 50), game.asked);
        assertEquals(200, authorized("GET", ClientWire.DIAGNOSTICS + "?since=1766700000000", "").status);
        assertEquals(new DiagnosticsQuery(null, 1766700000000L, 50), game.asked);
    }

    @Test
    void refusesADiagnosticsRequestItDoesNotUnderstand() throws IOException {
        for (String query : List.of("limit=0", "limit=201", "limit=-1", "limit=x", "limit=", "limit", "limit=5&limit=5",
                "limit=4294967297", "since=-1", "since=soon", "since=1&cursor=client-0b7f:42", "cursor=", "cursor=42",
                "cursor=agent-0b7f:42", "cursor=client-0b7f:-1", "cursor=client-0b7f:42x", "level=warn",
                "Limit=5", "")) {
            Response response = authorized("GET", ClientWire.DIAGNOSTICS + "?" + query, "");
            assertEquals(400, response.status, query);
            assertEquals("bad_request", response.error(), query);
        }
        assertNull(game.asked);
    }

    @Test
    void waitsExactlyAsAgreed() throws IOException {
        for (String name : List.of("matched", "pack-failed")) {
            JsonElement fixture = WireFixturesTest.read("wait-" + name + ".json");
            game.waited = JSON.fromJson(fixture, WaitReply.class);
            Response response = authorized("POST", ClientWire.WAIT, "{\"condition\":\"settled\"}");
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
            assertEquals(new WaitRequest("settled", null, 10_000), game.condition);
        }
        authorized("POST", ClientWire.WAIT, WireFixturesTest.read("wait-request.json").toString());
        assertEquals(new WaitRequest("screen_open", "Shop", 10_000), game.condition);
        authorized("POST", ClientWire.WAIT, WireFixturesTest.read("wait-pack-request.json").toString());
        assertEquals(new WaitRequest("pack_loaded", null, 10_000), game.condition);
    }

    @Test
    void refusesAWaitItDoesNotUnderstand() throws IOException {
        for (String body : List.of("", "{}", "{\"condition\":null}", "{\"condition\":\"rain\"}", "{\"condition\":1}",
                "{\"title\":\"Shop\"}", "{\"condition\":\"settled\",\"title\":\"Shop\"}",
                "{\"condition\":\"pack_loaded\",\"title\":\"Shop\"}", "{\"condition\":\"screen_open\",\"title\":1}",
                "{\"condition\":\"settled\",\"timeoutMillis\":0}",
                "{\"condition\":\"settled\",\"timeoutMillis\":60001}",
                "{\"condition\":\"settled\",\"ticks\":5}", "[]", "not json")) {
            Response response = authorized("POST", ClientWire.WAIT, body);
            assertEquals(400, response.status, body);
            assertEquals("bad_request", response.error(), body);
        }
        assertNull(game.condition);
    }

    @Test
    void actsExactlyAsAgreed() throws IOException {
        for (String name : List.of("act-break", "act-every-target")) {
            JsonElement fixture = WireFixturesTest.read(name + ".json");
            game.done = JSON.fromJson(fixture, ActResult.class);
            Response response = authorized("POST", ClientWire.ACT, WireFixturesTest.read("act-break-request.json")
                    .toString());
            assertEquals(200, response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
            assertEquals(new ActRequest("f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20", 0, 3, false, null, null, List.of(
                    new ActStep.LookBlock("0 151 2", null),
                    new ActStep.Press("key.attack", 600, List.of(), "broken", ActExpect.ofBlock("0 151 2", null)))),
                    game.toDo);
        }
    }

    @Test
    void tellsHowFarAFailedActCame() throws IOException {
        String request = WireFixturesTest.read("act-break-request.json").toString();
        for (String name : List.of(
                "error-act-busy", "error-act-out-of-reach", "error-act-command-not-listed")) {
            JsonObject fixture = WireFixturesTest.read(name + ".json").getAsJsonObject();
            ActFailure expected = JSON.fromJson(fixture, ActFailure.class);
            ClientError error = ClientError.of(expected.error()).orElseThrow();
            game.refusal = new Refusal(error, expected.message()).after(expected.ticks(), expected.results());
            Response response = authorized("POST", ClientWire.ACT, request);
            assertEquals(error.status(), response.status);
            assertEquals(fixture.toString(), response.json().toString(), name);
        }
        game.refusal = null;
        game.failure = new IllegalStateException("secret");
        assertEquals("{\"error\":\"internal\",\"message\":\"The mod failed: java.lang.IllegalStateException: ~. "
                + "The game log has the details.\",\"ticks\":0,\"results\":[]}",
                authorized("POST", ClientWire.ACT, request).body);
        Response malformed = authorized("POST", ClientWire.ACT, "{}");
        assertEquals(400, malformed.status);
        assertEquals("[]", malformed.json().get("results").toString());
        assertEquals(0, malformed.json().get("ticks").getAsInt());
    }

    @Test
    void releasesAHolder() throws IOException {
        Response response = authorized("DELETE", ClientWire.ACT,
                WireFixturesTest.read("act-release-request.json").toString());
        assertEquals(200, response.status);
        assertEquals("{}", response.body);
        assertEquals("f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20", game.released.holder());
        game.released = null;
        for (String body : List.of("", "{}", "{\"holder\":1}", "{\"holder\":\"me\"}",
                "{\"holder\":\"f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20\",\"why\":\"x\"}")) {
            assertEquals(400, authorized("DELETE", ClientWire.ACT, body).status, body);
        }
        assertNull(game.released);
    }

    @Test
    void rejoinsExactlyAsAgreed() throws IOException {
        String request = WireFixturesTest.read("rejoin-request.json").toString();
        for (String name : List.of("rejoin-joined", "rejoin-waiting", "rejoin-refused")) {
            JsonElement fixture = WireFixturesTest.read(name + ".json");
            game.joined = JSON.fromJson(fixture, RejoinReply.class);
            Response response = authorized("POST", ClientWire.REJOIN, request);
            assertEquals(200, response.status);
            assertEquals(fixture, response.json(), name);
            assertEquals(new RejoinRequest("f3c1c7de-2d0f-4c0e-8f3a-1b1f7d0f9a20", 0, 3, "127.0.0.1:25577", 8_250,
                    20_000), game.rejoined);
        }
        for (String name : List.of("error-not-paired", "error-not-restarted")) {
            JsonObject fixture = WireFixturesTest.read(name + ".json").getAsJsonObject();
            ClientError error = ClientError.of(fixture.get("error").getAsString()).orElseThrow();
            game.refusal = new Refusal(error, fixture.get("message").getAsString());
            Response response = authorized("POST", ClientWire.REJOIN, request);
            assertEquals(409, response.status);
            assertEquals(fixture, response.json());
        }
        game.rejoined = null;
        for (String body : List.of("", "{}", "[]", request.replace("8250", "-1"))) {
            assertEquals(400, authorized("POST", ClientWire.REJOIN, body).status, body);
        }
        assertEquals(404, authorized("GET", ClientWire.REJOIN, "").status);
        assertNull(game.rejoined);
    }

    @Test
    void usesTheDefaultsForAnEmptyScreenshotRequest() throws IOException {
        for (String body : List.of("", " ", "{}")) {
            game.requested = null;
            assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, body).status);
            assertEquals(new ScreenshotRequest(10_000, "none"), game.requested, body);
        }
    }

    @Test
    void refusesAScreenshotRequestItDoesNotUnderstand() throws IOException {
        for (String body : List.of("{\"region\":1}", "{\"timeoutMillis\":0}", "{\"timeoutMillis\":60001}",
                "{\"timeoutMillis\":-5}", "{\"timeoutMillis\":1.5}", "{\"timeoutMillis\":\"10\"}",
                "{\"timeoutMillis\":null}", "{\"timeoutMillis\":4294967297}", "{\"annotate\":\"Slots\"}",
                "{\"annotate\":null}", "{\"annotate\":true}", "[]", "1", "null", "{", "not json",
                "{\"width\":1920}", "{\"height\":1080}", "{\"width\":319,\"height\":240}",
                "{\"width\":320,\"height\":239}", "{\"width\":7681,\"height\":240}",
                "{\"width\":3841,\"height\":2160}", "{\"width\":1920.5,\"height\":1080}",
                "{\"width\":\"1920\",\"height\":1080}", "{\"width\":4294968576,\"height\":1080}",
                "{\"guiScale\":-1}", "{\"guiScale\":25}", "{\"guiScale\":\"auto\"}")) {
            Response response = authorized("POST", ClientWire.SCREENSHOT, body);
            assertEquals(400, response.status, body);
            assertEquals("bad_request", response.error(), body);
        }
        assertNull(game.requested);
    }

    @Test
    void passesOnWhyThereIsNoScreenshot() throws IOException {
        for (String name : List.of("error-server-not-allowed", "error-timeout")) {
            JsonObject fixture = WireFixturesTest.read(name + ".json").getAsJsonObject();
            ClientError error = ClientError.of(fixture.get("error").getAsString()).orElseThrow();
            game.refusal = new Refusal(error, fixture.get("message").getAsString());
            Response response = authorized("POST", ClientWire.SCREENSHOT, "");
            assertEquals(error.status(), response.status);
            assertEquals(fixture.toString(), response.json().toString());
        }
    }

    @Test
    void refusesAPictureTheResponseCannotHold() throws IOException {
        game.screenshot = new Screenshot("A".repeat(ClientWire.MAX_RESPONSE_BYTES), 1, 1, 1, true, null, true,
                List.of(), 3, 60, "play", 1, null, true, "gpu", null, 3);
        Response response = authorized("POST", ClientWire.SCREENSHOT, "");
        assertEquals(409, response.status);
        assertEquals("image_too_large", response.error());
    }

    @Test
    void refusesABodyOverTheLimitAndTakesOneAtTheLimit() throws IOException {
        String atLimit = "{}" + " ".repeat(ClientWire.MAX_REQUEST_BYTES - 2);
        assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, atLimit).status);
        game.requested = null;
        Response response = authorized("POST", ClientWire.SCREENSHOT, atLimit + " ");
        assertEquals(413, response.status);
        assertEquals("too_large", response.error());
        assertNull(game.requested);
    }

    @Test
    void refusesAMissingOrWrongToken() throws IOException {
        for (String headers : List.of("", "Authorization: Bearer wrong\r\n", "Authorization: Bearer \r\n",
                "Authorization: " + TOKEN + "\r\n")) {
            Response response = send("GET", ClientWire.HELLO, host(), headers, "");
            assertEquals(401, response.status, headers);
            assertEquals("unauthorized", response.error(), headers);
        }
    }

    @Test
    void refusesAnythingABrowserPageSends() throws IOException {
        Response response = send("GET", ClientWire.HELLO, host(), bearer() + "Origin: http://127.0.0.1\r\n", "");
        assertEquals(403, response.status);
        assertEquals("origin_not_allowed", response.error());
    }

    @Test
    void refusesAHostThatIsNotThisPort() throws IOException {
        for (String host : List.of("evil.example:" + server.port(), "127.0.0.1", "127.0.0.1:1")) {
            Response response = send("GET", ClientWire.HELLO, host, bearer(), "");
            assertEquals(403, response.status, host);
            assertEquals("host_not_allowed", response.error(), host);
        }
        assertEquals(200, send("GET", ClientWire.HELLO, "localhost:" + server.port(), bearer(), "").status);
    }

    @Test
    void doesNothingForARefusedRequest() throws IOException {
        restart(true);
        send("POST", "/harness/quit", host(), "", "");
        send("POST", ClientWire.SCREENSHOT, host(), "Authorization: Bearer wrong\r\n", "");
        assertEquals(1, game.quit.getCount());
        assertNull(game.requested);
        assertEquals(0, game.authenticated.get());
        authorized("GET", ClientWire.HELLO, "");
        assertEquals(1, game.authenticated.get());
    }

    @Test
    void saysHelloWhileAScreenshotIsWaiting() throws Exception {
        game.held = new CountDownLatch(1);
        CompletableFuture<Response> waiting = screenshotInBackground();
        assertTrue(game.screenshotAsked.await(5, TimeUnit.SECONDS));
        assertEquals(200, authorized("GET", ClientWire.HELLO, "").status);
        assertFalse(waiting.isDone());
        game.held.countDown();
        assertEquals(200, waiting.get(5, TimeUnit.SECONDS).status);
    }

    @Test
    void answersAsManyRequestsAtOnceAsItTakes() throws Exception {
        game.held = new CountDownLatch(1);
        game.screenshotAsked = new CountDownLatch(ControlServer.MOST_REQUESTS);
        List<CompletableFuture<Response>> waiting = new ArrayList<>();
        for (int i = 0; i < ControlServer.MOST_REQUESTS; i++) {
            waiting.add(screenshotInBackground());
        }
        assertTrue(game.screenshotAsked.await(5, TimeUnit.SECONDS));
        for (String path : List.of(ClientWire.SCREENSHOT, ClientWire.WAIT, ClientWire.ACT)) {
            Response surplus = authorized("POST", path, "");
            assertEquals(409, surplus.status);
            assertEquals("busy", surplus.error());
        }
        assertQuickRequestsAreAnswered();
        game.held.countDown();
        for (CompletableFuture<Response> answer : waiting) {
            assertEquals(200, answer.get(5, TimeUnit.SECONDS).status);
        }
    }

    @Test
    void answersWhileConnectionsWithoutATokenNeverFinish() throws Exception {
        String unfinished = "POST " + ClientWire.SCREENSHOT + " HTTP/1.1\r\nHost: " + host()
                + "\r\nAuthorization: Bearer wrong\r\nContent-Length: 1000\r\n\r\n";
        List<Socket> sockets = new ArrayList<>();
        try {
            for (String start : List.of("G", unfinished)) {
                for (int i = 0; i < 3 * ControlServer.MOST_REQUESTS; i++) {
                    sockets.add(started(start));
                }
                assertQuickRequestsAreAnswered();
                assertEquals(200, authorized("POST", ClientWire.SCREENSHOT, "").status);
            }
        } finally {
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    @Test
    void finishesARequestWithATokenWhenConnectionsWithoutOneArrive() throws Exception {
        game.releasing = new CountDownLatch(1);
        game.releaseAsked = new CountDownLatch(1);
        CompletableFuture<Response> releasing = inBackground("DELETE", ClientWire.ACT, RELEASE);
        assertTrue(game.releaseAsked.await(5, TimeUnit.SECONDS));
        List<Socket> sockets = new ArrayList<>();
        try {
            for (int i = 0; i < 3 * ControlServer.MOST_REQUESTS; i++) {
                sockets.add(halfARequest());
            }
            assertEquals(200, authorized("GET", ClientWire.HELLO, "").status);
            game.releasing.countDown();
            assertEquals(200, releasing.get(5, TimeUnit.SECONDS).status);
        } finally {
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    private void assertQuickRequestsAreAnswered() throws IOException {
        game.released = null;
        assertEquals(200, authorized("GET", ClientWire.HELLO, "").status);
        assertEquals(200, authorized("DELETE", ClientWire.ACT, RELEASE).status);
        assertNotNull(game.released);
        assertEquals(401, send("POST", ClientWire.SCREENSHOT, host(), "Authorization: Bearer wrong\r\n", "").status);
    }

    @Test
    void closesTheConnectionsItHasNoThreadFor() throws Exception {
        List<Socket> sockets = new ArrayList<>();
        AtomicInteger closed = new AtomicInteger();
        CountDownLatch surplus = new CountDownLatch(2 * ControlServer.MOST_REQUESTS);
        try {
            for (int i = 0; i < 3 * ControlServer.MOST_REQUESTS; i++) {
                Socket socket = halfARequest();
                sockets.add(socket);
                Thread.ofVirtual().start(() -> {
                    if (closedByTheServer(socket)) {
                        closed.incrementAndGet();
                        surplus.countDown();
                    }
                });
            }
            assertTrue(surplus.await(10, TimeUnit.SECONDS), closed + " were closed");
            assertEquals(2 * ControlServer.MOST_REQUESTS, closed.get());
        } finally {
            for (Socket socket : sockets) {
                socket.close();
            }
        }
    }

    @Test
    void warnsOnceWhenItStartsWithTheHarnessOpen() throws IOException {
        List<String> warnings = new CopyOnWriteArrayList<>();
        AbstractAppender appender = new AbstractAppender("warnings", null, null, true, Property.EMPTY_ARRAY) {
            @Override
            public void append(LogEvent event) {
                if (event.getLevel() == Level.WARN && event.getLoggerName().equals("vitaminmcp-client")) {
                    warnings.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        LoggerConfig log = ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger();
        log.addAppender(appender, null, null);
        try {
            restart(false);
            assertEquals(List.of(), warnings);
            restart(true);
            assertEquals(1, warnings.size());
            assertTrue(warnings.getFirst().startsWith("The test harness is open."), warnings.toString());
        } finally {
            log.removeAppender("warnings");
        }
    }

    @Test
    void keepsTheHarnessClosedUnlessTheGameWasStartedWithIt() throws IOException {
        String input = "{\"steps\":[{\"type\":\"wait\",\"ticks\":1}]}";
        for (String[] route : new String[][] {{"GET", "/harness/state", ""}, {"POST", "/harness/input", input},
                {"GET", "/harness/window", ""}, {"POST", "/harness/quit", ""}}) {
            Response response = authorized(route[0], route[1], route[2]);
            assertEquals(404, response.status, route[1]);
            assertEquals("not_found", response.error(), route[1]);
        }
        assertEquals(1, game.quit.getCount());
        assertEquals(0, game.inputs.get());
    }

    @Test
    void reportsTheHarnessStateWithEveryAgreedField() throws IOException {
        restart(true);
        Response response = authorized("GET", "/harness/state", "");
        assertEquals(200, response.status);
        assertEquals("{\"inWorld\":true,\"screen\":null,\"focused\":false,\"minimized\":false,"
                + "\"reloading\":false,\"terrainReady\":false,\"pointingAtBlock\":null,\"hoveredSlot\":13,"
                + "\"frame\":42,\"renderer\":\"Test GPU\"}", response.body);
    }

    @Test
    void runsInputAndReportsHowItEnded() throws IOException {
        restart(true);
        Response response = authorized("POST", "/harness/input",
                "{\"steps\":[{\"type\":\"press\",\"key\":\"key.keyboard.w\",\"ticks\":3}]}");
        assertEquals("{\"ticks\":3,\"screen\":\"Crafting\",\"mouseGrabbed\":false}", response.body);
        assertEquals(400, authorized("POST", "/harness/input", "not json").status);
    }

    @Test
    void theHarnessShowsTheWindowAndSaysWhenNoFrameCame() throws IOException {
        restart(true);
        Response late = authorized("GET", "/harness/window", "");
        assertEquals(409, late.status);
        assertTrue(late.body.contains("the game showed no frame"), late.body);
        game.window = CompletableFuture.completedFuture(new WindowPicture(2, 1, 1920, 1080, 4, "AAAA"));
        Response shown = authorized("GET", "/harness/window", "");
        assertEquals(200, shown.status);
        assertEquals("{\"width\":2,\"height\":1,\"drawnWidth\":1920,\"drawnHeight\":1080,\"drawnGuiScale\":4,"
                + "\"rgbFromTheBottom\":\"AAAA\"}", shown.body);
    }

    @Test
    void quitsOnlyAfterAnswering() throws Exception {
        restart(true);
        assertEquals(200, authorized("POST", "/harness/quit", "").status);
        assertTrue(game.quit.await(5, TimeUnit.SECONDS));
    }

    @Test
    void doesNotKnowOtherRoutes() throws IOException {
        restart(true);
        for (String path : List.of("/", "/state", "/input", "/quit", "/capture?name=01-a", "/v1/state",
                "/v1/diagnostics", "/v1/acts", "/harness/capture", "/harness/quit/")) {
            assertEquals(404, authorized("POST", path, "").status, path);
        }
        assertEquals(404, authorized("GET", "/harness/quit", "").status);
        assertEquals(404, authorized("POST", ClientWire.HELLO, "").status);
        assertEquals(404, authorized("GET", ClientWire.WAIT, "").status);
        assertEquals(404, authorized("GET", ClientWire.ACT, "").status);
        assertEquals(1, game.quit.getCount());
    }

    private CompletableFuture<Response> screenshotInBackground() {
        return inBackground("POST", ClientWire.SCREENSHOT, "");
    }

    private CompletableFuture<Response> inBackground(String method, String target, String body) {
        CompletableFuture<Response> answer = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                answer.complete(authorized(method, target, body));
            } catch (IOException | RuntimeException failure) {
                answer.completeExceptionally(failure);
            }
        });
        return answer;
    }

    private Socket halfARequest() throws IOException {
        return started("G");
    }

    private Socket started(String start) throws IOException {
        Socket socket = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), server.port());
        socket.setSoTimeout(30_000);
        socket.getOutputStream().write(start.getBytes(StandardCharsets.UTF_8));
        return socket;
    }

    private static boolean closedByTheServer(Socket socket) {
        try {
            return socket.getInputStream().read() == -1;
        } catch (SocketTimeoutException stillOpen) {
            return false;
        } catch (IOException reset) {
            return !socket.isClosed();
        }
    }

    private String host() {
        return "127.0.0.1:" + server.port();
    }

    private static String bearer() {
        return "Authorization: Bearer " + TOKEN + "\r\n";
    }

    @Test
    void startsAndStopsARecordingExactlyAsAgreed() throws IOException {
        JsonElement running = WireFixturesTest.read("recording-running.json");
        game.recording = JSON.fromJson(running, Recording.class);
        Response started = authorized("POST", ClientWire.RECORD, "{\"maxMillis\":5000}");
        assertEquals(200, started.status);
        assertEquals(running.toString(), started.json().toString());
        assertEquals(new RecordRequest(5_000), game.recordingAsked);

        JsonElement ended = WireFixturesTest.read("recording-ended.json");
        game.recording = JSON.fromJson(ended, Recording.class);
        Response stopped = authorized("DELETE", ClientWire.RECORD, "");
        assertEquals(200, stopped.status);
        assertEquals(ended.toString(), stopped.json().toString());
        assertNull(game.stopped);
        assertEquals(200, authorized("DELETE", ClientWire.RECORD + "?recording=some-id", "").status);
        assertEquals("some-id", game.stopped);
        assertEquals("bad_request", authorized("DELETE", ClientWire.RECORD + "?id=some-id", "").error());

        JsonObject none = WireFixturesTest.read("error-not-recording.json").getAsJsonObject();
        game.refusal = new Refusal(ClientError.NOT_RECORDING, none.get("message").getAsString());
        for (Response refused : List.of(authorized("DELETE", ClientWire.RECORD, ""),
                authorized("GET", ClientWire.RECORD_FRAMES + "?recording=a", ""))) {
            assertEquals(409, refused.status);
            assertEquals(none.toString(), refused.json().toString());
        }
    }

    @Test
    void sendsTheRecordedPicturesAsTheyAre() throws IOException {
        game.film = "0123456789".repeat(50_000).getBytes(StandardCharsets.UTF_8);
        Response whole = authorized("GET", ClientWire.RECORD_FRAMES + "?recording=some-id", "");
        assertEquals(200, whole.status);
        assertEquals("0123456789".repeat(50_000), whole.body);
        assertEquals("some-id", game.read);
        game.film = new byte[0];
        Response empty = authorized("GET", ClientWire.RECORD_FRAMES + "?recording=some-id", "");
        assertEquals(200, empty.status);
        assertEquals("", empty.body);
    }

    @Test
    void aRecordingThatBreaksOffEndsBeforeItsLength() throws IOException {
        game.film = new byte[100_000];
        game.breaksAfter = 70_000;
        String answer = raw("GET", ClientWire.RECORD_FRAMES + "?recording=some-id", host(), bearer(), "");
        assertTrue(answer.toLowerCase(Locale.ROOT).contains("content-length: 100000\r\n"), answer.substring(0, 200));
        assertEquals(70_000, answer.substring(answer.indexOf("\r\n\r\n") + 4).length());
    }

    @Test
    void refusesToReadARecordingThatIsNotNamed() throws IOException {
        for (String query : List.of("", "?recording=a&recording=b", "?recording=a&from=1", "?id=a")) {
            assertEquals("bad_request", authorized("GET", ClientWire.RECORD_FRAMES + query, "").error(), query);
        }
        assertNull(game.read);
    }

    private Response authorized(String method, String target, String body) throws IOException {
        return send(method, target, host(), bearer(), body);
    }

    private Response send(String method, String target, String host, String headers, String body)
            throws IOException {
        String answer = raw(method, target, host, headers, body);
        int blank = answer.indexOf("\r\n\r\n");
        return new Response(Integer.parseInt(answer.split(" ")[1]), answer.substring(blank + 4));
    }

    private String raw(String method, String target, String host, String headers, String body) throws IOException {
        try (Socket socket = new Socket(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), server.port())) {
            socket.setSoTimeout(5000);
            byte[] content = body.getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write((method + " " + target + " HTTP/1.1\r\nHost: " + host + "\r\n"
                    + headers + "Connection: close\r\nContent-Length: " + content.length + "\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().write(content);
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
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
        private final AtomicInteger authenticated = new AtomicInteger();
        private final AtomicInteger inputs = new AtomicInteger();
        private final CountDownLatch quit = new CountDownLatch(1);
        private volatile CountDownLatch screenshotAsked = new CountDownLatch(1);
        private volatile CountDownLatch held = new CountDownLatch(0);
        private volatile CountDownLatch releaseAsked = new CountDownLatch(1);
        private volatile CountDownLatch releasing = new CountDownLatch(0);
        private volatile ClientHello hello =
                new ClientHello(1, "id", "0", "0", List.of(), "title", 0, null, null, false);
        private volatile Screenshot screenshot =
                new Screenshot("", 1, 1, 1, true, null, true, List.of(), 3, 60, "play", 1, null, true, "gpu", null, 3);
        private volatile ScreenshotRequest requested;
        private volatile Refusal refusal;
        private volatile RuntimeException failure;
        private volatile ClientState looked;
        private volatile ClientDiagnostics diagnosed;
        private volatile DiagnosticsQuery asked;
        private volatile WaitReply waited;
        private volatile WaitRequest condition;
        private volatile ActRequest toDo;
        private volatile ActResult done;
        private volatile ActRelease released;
        private volatile RejoinRequest rejoined;
        private volatile RejoinReply joined;
        private volatile RecordRequest recordingAsked;
        private volatile Recording recording;
        private volatile String read;
        private volatile String stopped;
        private volatile byte[] film = new byte[0];
        private volatile int breaksAfter = Integer.MAX_VALUE;
        private volatile CompletableFuture<WindowPicture> window = new CompletableFuture<>();

        @Override
        public void authenticated() {
            authenticated.incrementAndGet();
        }

        @Override
        public ClientHello hello() {
            return hello;
        }

        @Override
        public Screenshot screenshot(ScreenshotRequest request) {
            requested = request;
            screenshotAsked.countDown();
            try {
                assertTrue(held.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            if (refusal != null) {
                throw refusal;
            }
            return screenshot;
        }

        @Override
        public ClientState look() {
            if (failure != null) {
                throw failure;
            }
            return looked;
        }

        @Override
        public ClientDiagnostics diagnose(DiagnosticsQuery query) {
            asked = query;
            return diagnosed;
        }

        @Override
        public WaitReply await(WaitRequest request) {
            condition = request;
            return waited;
        }

        @Override
        public ActResult act(ActRequest request) {
            toDo = request;
            if (refusal != null) {
                throw refusal;
            }
            if (failure != null) {
                throw failure;
            }
            return done;
        }

        @Override
        public void release(ActRelease request) {
            releaseAsked.countDown();
            try {
                assertTrue(releasing.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                throw new IllegalStateException(interrupted);
            }
            released = request;
        }

        @Override
        public RejoinReply rejoin(RejoinRequest request) {
            rejoined = request;
            if (refusal != null) {
                throw refusal;
            }
            return joined;
        }

        @Override
        public Recording record(RecordRequest request) {
            recordingAsked = request;
            if (refusal != null) {
                throw refusal;
            }
            return recording;
        }

        @Override
        public Recording stopRecording(String id) {
            stopped = id;
            if (refusal != null) {
                throw refusal;
            }
            return recording;
        }

        @Override
        public Recorder.Reel recorded(String id) {
            read = id;
            if (refusal != null) {
                throw refusal;
            }
            return new Recorder.Reel() {
                @Override
                public long bytes() {
                    return film.length;
                }

                @Override
                public void writeTo(OutputStream out) throws IOException {
                    out.write(film, 0, Math.min(film.length, breaksAfter));
                    if (breaksAfter < film.length) {
                        throw new IOException("Another recording has started");
                    }
                }
            };
        }

        @Override
        public GameState state() {
            return new GameState(true, null, false, false, false, false, null, 13, frame.getAndIncrement(), "Test GPU");
        }

        @Override
        public CompletableFuture<InputOutcome> input(InputScript script) {
            inputs.incrementAndGet();
            return CompletableFuture.completedFuture(new InputOutcome(script.ticks(), "Crafting", false));
        }

        @Override
        public CompletableFuture<WindowPicture> window() {
            return window;
        }

        @Override
        public String inOneLine(String text) {
            return text.replace("secret", "~");
        }

        @Override
        public void quit() {
            quit.countDown();
        }
    }
}
