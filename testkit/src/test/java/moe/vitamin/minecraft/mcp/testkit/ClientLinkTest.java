package moe.vitamin.minecraft.mcp.testkit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.BindException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import moe.vitamin.minecraft.mcp.contract.client.ActFailure;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
import moe.vitamin.minecraft.mcp.contract.client.ClientLogCursor;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.DiagnosticsQuery;
import moe.vitamin.minecraft.mcp.contract.client.RecordRequest;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.contract.client.Recording;
import moe.vitamin.minecraft.mcp.contract.client.RejoinReply;
import moe.vitamin.minecraft.mcp.contract.client.RejoinRequest;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.ScreenshotRequest;
import moe.vitamin.minecraft.mcp.contract.client.WaitReply;
import moe.vitamin.minecraft.mcp.contract.client.WaitRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

class ClientLinkTest {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .addMixIn(ActStep.class, ClientLink.NamedStep.class)
            .addMixIn(ActRequest.class, ClientLink.JoiningOnlyWhenItIs.class);
    private static final CompletableFuture<Void> NEVER = new CompletableFuture<>();
    private static final Path FIXTURES = Path.of("..", "contract", "src", "test", "resources",
            "client-wire");
    private static final String ID = "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11";
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TempDir
    Path home;

    private final ClientLink link = new ClientLink();
    private final List<String> seen = new ArrayList<>();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private String realHome;
    private HttpServer mod;
    private volatile int status = 200;
    private volatile byte[] hello;
    private volatile byte[] screenshot;
    private volatile byte[] state;
    private volatile byte[] waited;
    private volatile byte[] acted;
    private volatile byte[] rejoined;
    private volatile byte[] recording;
    private volatile byte[] frames = {};
    private volatile int framesPromised = -1;
    private volatile CountDownLatch heldBack = new CountDownLatch(0);

    @BeforeEach
    void start() throws IOException {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());

        hello = fixture("hello-play.json");
        screenshot = fixture("screenshot-settled.json");
        state = fixture("state-container.json");
        waited = fixture("wait-matched.json");
        acted = fixture("act-break.json");
        rejoined = fixture("rejoin-joined.json");
        recording = fixture("recording-running.json");
        mod = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        mod.createContext(ClientWire.HELLO, exchange -> answer(exchange, hello));
        mod.createContext(ClientWire.SCREENSHOT, exchange -> answer(exchange, screenshot));
        mod.createContext(ClientWire.STATE, exchange -> answer(exchange, state));
        mod.createContext(ClientWire.DIAGNOSTICS,
                exchange -> answer(exchange, fixture("diagnostics-broken-packs.json")));
        mod.createContext(ClientWire.WAIT, exchange -> answer(exchange, waited, heldBack));
        mod.createContext(ClientWire.REJOIN, exchange -> answer(exchange, rejoined, heldBack));
        mod.createContext(ClientWire.RECORD, exchange -> answer(exchange, recording));
        mod.createContext(ClientWire.RECORD_FRAMES, this::frames);
        mod.createContext(ClientWire.ACT, exchange -> {
            boolean release = "DELETE".equals(exchange.getRequestMethod());
            answer(exchange, release ? "{}".getBytes(StandardCharsets.UTF_8) : acted,
                    release ? new CountDownLatch(0) : heldBack);
        });
        mod.setExecutor(threads);
        mod.start();
    }

    @AfterEach
    void stop() {
        heldBack.countDown();
        threads.shutdown();
        if (mod != null) {
            mod.stop(0);
        }
        link.close();
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }

    @Test
    void everyFixtureSurvivesTheRoundTrip() throws IOException {
        roundTrip("hello-configuration.json", ClientHello.class);
        roundTrip("hello-disconnected.json", ClientHello.class);
        roundTrip("hello-not-allowed.json", ClientHello.class);
        roundTrip("hello-play.json", ClientHello.class);
        roundTrip("hello-title.json", ClientHello.class);
        roundTrip("screenshot-disconnected.json", Screenshot.class);
        roundTrip("screenshot-request.json", ScreenshotRequest.class);
        roundTrip("screenshot-settled.json", Screenshot.class);
        roundTrip("screenshot-unsettled.json", Screenshot.class);
        roundTrip("screenshot-slots.json", Screenshot.class);
        roundTrip("screenshot-slots-request.json", ScreenshotRequest.class);
        roundTrip("screenshot-resized-request.json", ScreenshotRequest.class);
        roundTrip("state-container.json", ClientState.class);
        roundTrip("state-disconnected.json", ClientState.class);
        roundTrip("state-window.json", ClientState.class);
        roundTrip("diagnostics-broken-packs.json", ClientDiagnostics.class);
        roundTrip("diagnostics-disconnected.json", ClientDiagnostics.class);
        roundTrip("wait-matched.json", WaitReply.class);
        roundTrip("wait-pack-failed.json", WaitReply.class);
        roundTrip("wait-pack-request.json", WaitRequest.class);
        roundTrip("wait-request.json", WaitRequest.class);
        roundTrip("act-break-request.json", ActRequest.class);
        roundTrip("act-every-step-request.json", ActRequest.class);
        roundTrip("act-release-request.json", ActRelease.class);
        roundTrip("act-proxy-command-request.json", ActRequest.class);
        roundTrip("act-break.json", ActResult.class);
        roundTrip("act-proxy-command.json", ActResult.class);
        roundTrip("act-every-target.json", ActResult.class);
        roundTrip("error-act-busy.json", ActFailure.class);
        roundTrip("error-act-out-of-reach.json", ActFailure.class);
        roundTrip("error-act-command-not-listed.json", ActFailure.class);
        roundTrip("rejoin-request.json", RejoinRequest.class);
        roundTrip("rejoin-joined.json", RejoinReply.class);
        roundTrip("rejoin-refused.json", RejoinReply.class);
        roundTrip("rejoin-waiting.json", RejoinReply.class);
        roundTrip("record-request.json", RecordRequest.class);
        roundTrip("recording-running.json", Recording.class);
        roundTrip("recording-ended.json", Recording.class);
    }

    @Test
    void startsAndStopsARecordingInTheAgreedShape() throws IOException {
        ClientLink.Client client = recordingClient();

        Recording running = link.startRecording(client, new RecordRequest(60_000));
        recording = fixture("recording-ended.json");
        Recording ended = link.stopRecording(client, running.id());

        assertEquals(MAPPER.readValue(fixture("recording-running.json"), Recording.class), running);
        assertEquals(MAPPER.readValue(fixture("recording-ended.json"), Recording.class), ended);
        assertEquals(List.of("POST /v1/record Bearer secret null "
                        + MAPPER.readTree(fixture("record-request.json")),
                "DELETE /v1/record?recording=" + running.id() + " Bearer secret null "), seen);
    }

    @Test
    void aRefusedRecordingSaysWhy() throws IOException {
        ClientLink.Client client = recordingClient();
        status = 409;
        recording = fixture("error-not-recording.json");
        for (Executable call : List.<Executable>of(() -> link.stopRecording(client, null),
                () -> link.startRecording(client, new RecordRequest(1_000)),
                () -> link.frames(client, recordingOf(1), NEVER))) {
            frames = recording;
            ClientLink.ClientException refused =
                    assertThrows(ClientLink.ClientException.class, call);
            assertEquals(ClientError.NOT_RECORDING.wire(), refused.code());
            assertEquals("This game has no recording. Start one first.", refused.getMessage());
        }
    }

    @Test
    void stopsARecordingAgainWhenTheConnectionBreaksButNeverStartsOneTwice() throws IOException {
        ClientLink.Client client = recordingClient();
        AtomicInteger broken = new AtomicInteger(1);
        mod.removeContext(ClientWire.RECORD);
        mod.createContext(ClientWire.RECORD, exchange -> {
            if (broken.getAndDecrement() > 0) {
                seen.add("broken " + exchange.getRequestMethod());
                exchange.close();
            } else {
                answer(exchange, recording);
            }
        });
        recording = fixture("recording-ended.json");

        assertEquals(371, link.stopRecording(client, null).frames());
        broken.set(1);
        assertEquals(ClientLink.NO_CLIENT, assertThrows(ClientLink.ClientException.class,
                () -> link.startRecording(client, new RecordRequest(1_000))).code());

        assertEquals(List.of("broken DELETE", "DELETE /v1/record Bearer secret null ",
                "broken POST"), seen);
    }

    @Test
    void readsTheFramesOneByOneAndAsOftenAsAsked() throws IOException {
        ClientLink.Client client = recordingClient();
        frames = framesAt(0, 34, 1_000);

        for (int time = 0; time < 2; time++) {
            try (ClientLink.Frames read = link.frames(client, recordingOf(3), NEVER)) {
                for (int millis : new int[] {0, 34, 1_000}) {
                    RecordedFrame frame = read.next();
                    assertEquals(millis, frame.millis());
                    assertArrayEquals(picture(millis), frame.jpeg());
                }
                assertNull(read.next());
            }
        }

        String asked = "GET /v1/record/frames?recording=a+recording%261 Bearer secret null ";
        assertEquals(List.of(asked, asked), seen);
    }

    @Test
    void framesThatBreakOffAreAnErrorAndNotAShorterRecording() throws IOException {
        ClientLink.Client client = recordingClient();
        byte[] all = framesAt(0, 34, 67);
        int each = all.length / 3;

        for (int length : new int[] {all.length - 1, 2 * each + 3}) {
            frames = Arrays.copyOf(all, length);
            assertBreaksOff(client, 2, ClientLink.NO_CLIENT);
        }
        frames = Arrays.copyOf(all, 2 * each);
        assertBreaksOff(client, 2, ClientLink.NO_CLIENT);

        framesPromised = all.length;
        for (int length : new int[] {all.length - 1, 2 * each}) {
            frames = Arrays.copyOf(all, length);
            assertBreaksOff(client, 2, ClientLink.NO_CLIENT);
        }
    }

    @Test
    void framesThatStopComingAreGivenUpOn() throws IOException {
        ClientLink.Client client = recordingClient();
        frames = framesAt(0, 34);
        heldBack = new CountDownLatch(1);

        assertTrue(assertBreaksOff(client, 2, ClientError.TIMEOUT.wire())
                .contains("sent nothing for 700 ms"));
    }

    @Test
    void readingFramesEndsOnceItIsCancelled() throws Exception {
        ClientLink.Client client = recordingClient();
        frames = framesAt(0);
        heldBack = new CountDownLatch(1);
        CompletableFuture<Void> stopped = new CompletableFuture<>();
        ClientLink.Frames read = link.frames(client, recordingOf(2), stopped);
        assertEquals(0, read.next().millis());
        CompletableFuture<RecordedFrame> next = CompletableFuture.supplyAsync(read::next, threads);
        assertFalse(next.isDone());

        stopped.complete(null);

        CompletionException ended = assertThrows(CompletionException.class,
                () -> next.orTimeout(5, TimeUnit.SECONDS).join());
        assertEquals(ClientError.CANCELLED.wire(),
                ((ClientLink.ClientException) ended.getCause()).code());
        assertEquals(ClientError.CANCELLED.wire(), assertThrows(ClientLink.ClientException.class,
                () -> link.frames(client, recordingOf(2), stopped).next()).code());
    }

    private String assertBreaksOff(ClientLink.Client client, int whole, String code) {
        try (ClientLink.Frames read = link.frames(
                client, recordingOf(3), NEVER, Duration.ofMillis(700))) {
            for (int i = 0; i < whole; i++) {
                read.next();
            }
            ClientLink.ClientException broken =
                    assertThrows(ClientLink.ClientException.class, read::next);
            assertEquals(code, broken.code(), broken.getMessage());
            assertTrue(broken.getMessage().startsWith(
                    "The recording broke off after " + whole + " of 3 frames ("),
                    broken.getMessage());
            return broken.getMessage();
        }
    }

    private static byte[] framesAt(int... times) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int millis : times) {
            new RecordedFrame(millis, picture(millis)).write(new DataOutputStream(bytes));
        }
        return bytes.toByteArray();
    }

    private static byte[] picture(int millis) {
        byte[] picture = new byte[50_000];
        Arrays.fill(picture, (byte) millis);
        return picture;
    }

    private static Recording recordingOf(int frames) {
        return new Recording("a recording&1", false, Recording.ENDED_STOPPED, 1920, 1080, frames, 0,
                2_000, 1);
    }

    private ClientLink.Client recordingClient() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ObjectNode hello = MAPPER.valueToTree(client(handshake).hello());
        hello.withArray("features").add("record");
        return new ClientLink.Client(handshake, MAPPER.treeToValue(hello, ClientHello.class));
    }

    private void frames(HttpExchange exchange) throws IOException {
        try (exchange) {
            seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + exchange.getRequestHeaders().getFirst("Authorization") + " "
                    + exchange.getRequestHeaders().getFirst("Origin") + " ");
            exchange.sendResponseHeaders(status, framesPromised < 0 ? 0 : framesPromised);
            exchange.getResponseBody().write(frames);
            exchange.getResponseBody().flush();
            heldBack.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void sendsEveryStepAndTheReleaseInTheAgreedShape() throws IOException {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));

        ActResult broken = link.act(client, request("act-break-request.json"), NEVER);
        acted = fixture("act-every-target.json");
        ActResult every = link.act(client, request("act-every-step-request.json"), NEVER);
        link.release(client.handshake(),
                MAPPER.readValue(fixture("act-release-request.json"), ActRelease.class)).join();

        assertEquals(MAPPER.readValue(fixture("act-break.json"), ActResult.class), broken);
        assertEquals("0b9a3f52-7a35-4b7e-9f41-6b0f2f8d4c11", every.results().get(0).at().entity());
        String asked = " /v1/act Bearer secret null ";
        assertEquals(List.of(
                "POST" + asked + MAPPER.readTree(fixture("act-break-request.json")),
                "POST" + asked + MAPPER.readTree(fixture("act-every-step-request.json")),
                "DELETE" + asked + MAPPER.readTree(fixture("act-release-request.json"))), seen);
    }

    @Test
    void stepsForAJoiningPlayerGoOnlyToAModThatKnowsThem() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ClientLink.Client before = client(handshake);
        refusedAsTooOld("act_joining",
                () -> link.act(before, request("act-joining-request.json"), NEVER));
        assertEquals(List.of(), seen);

        ObjectNode hello = MAPPER.valueToTree(before.hello());
        hello.withArray("features").add("act_joining");
        link.act(new ClientLink.Client(handshake, MAPPER.treeToValue(hello, ClientHello.class)),
                request("act-joining-request.json"), NEVER);
        assertEquals(List.of("POST /v1/act Bearer secret null "
                + MAPPER.readTree(fixture("act-joining-request.json"))), seen);
    }

    @Test
    void aProxyCommandAndARejoinGoOnlyToAModThatKnowsThem() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ClientLink.Client before = client(handshake);
        RejoinRequest again = MAPPER.readValue(fixture("rejoin-request.json"), RejoinRequest.class);
        refusedAsTooOld("proxy_command",
                () -> link.act(before, request("act-proxy-command-request.json"), NEVER));
        refusedAsTooOld("rejoin", () -> link.rejoin(before, again, NEVER));
        assertEquals(List.of(), seen);

        ObjectNode hello = MAPPER.valueToTree(before.hello());
        hello.withArray("features").add("proxy_command").add("rejoin");
        ClientLink.Client knowing =
                new ClientLink.Client(handshake, MAPPER.treeToValue(hello, ClientHello.class));
        acted = fixture("act-proxy-command.json");
        link.act(knowing, request("act-proxy-command-request.json"), NEVER);
        for (String name : List.of("rejoin-joined.json", "rejoin-refused.json",
                "rejoin-waiting.json")) {
            rejoined = fixture(name);
            assertEquals(MAPPER.readValue(fixture(name), RejoinReply.class),
                    link.rejoin(knowing, again, NEVER));
        }
        String asked = "POST /v1/rejoin Bearer secret null "
                + MAPPER.readTree(fixture("rejoin-request.json"));
        assertEquals(List.of("POST /v1/act Bearer secret null "
                + MAPPER.readTree(fixture("act-proxy-command-request.json")),
                asked, asked, asked), seen);
    }

    @Test
    void aRefusedRejoinSaysWhyAndGivingTheControlsBackEndsIt() throws IOException {
        ObjectNode hello = (ObjectNode) MAPPER.readTree(fixture("hello-play.json"));
        hello.putArray("features").add("rejoin");
        ClientLink.Client client = new ClientLink.Client(
                handshake(ID, mod.getAddress().getPort(), 1),
                MAPPER.treeToValue(hello, ClientHello.class));
        RejoinRequest again = MAPPER.readValue(fixture("rejoin-request.json"), RejoinRequest.class);
        status = 409;
        for (String name : List.of("error-not-paired.json", "error-not-restarted.json")) {
            rejoined = fixture(name);
            ClientLink.ClientException refused = assertThrows(ClientLink.ClientException.class,
                    () -> link.rejoin(client, again, NEVER));
            assertEquals(MAPPER.readTree(fixture(name)).path("error").asText(), refused.code());
            assertEquals(MAPPER.readTree(fixture(name)).path("message").asText(),
                    refused.getMessage());
        }

        heldBack = new CountDownLatch(1);
        assertEquals(ClientError.CANCELLED.wire(), assertThrows(ClientLink.ClientException.class,
                () -> link.rejoin(client, again, CompletableFuture.completedFuture(null))).code());
    }

    @Test
    void aFailedActKeepsWhatWasDoneBefore() throws IOException {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        status = 409;
        for (String name : List.of("error-act-busy.json", "error-act-out-of-reach.json",
                "error-act-command-not-listed.json")) {
            acted = fixture(name);

            ClientLink.ClientException failed = assertThrows(ClientLink.ClientException.class,
                    () -> link.act(client, request("act-break-request.json"), NEVER));

            ActFailure expected = MAPPER.readValue(fixture(name), ActFailure.class);
            assertEquals(expected.error(), failed.code());
            assertEquals(expected.message(), failed.getMessage());
            assertEquals(expected, failed.act());
        }

        acted = "{\"error\":\"unauthorized\",\"message\":\"No.\"}"
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(null, assertThrows(ClientLink.ClientException.class,
                () -> link.act(client, request("act-break-request.json"), NEVER)).act());
    }

    @Test
    void stopsWaitingForAnActOnceTheControlsAreGivenBack() throws Exception {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        heldBack = new CountDownLatch(1);
        CompletableFuture<Void> stopped = new CompletableFuture<>();
        CompletableFuture<ActResult> act = CompletableFuture.supplyAsync(() -> {
            try {
                return link.act(client, request("act-break-request.json"), stopped);
            } catch (IOException e) {
                throw new CompletionException(e);
            }
        }, threads);
        assertFalse(act.isDone());

        stopped.complete(null);

        CompletionException ended = assertThrows(CompletionException.class,
                () -> act.orTimeout(10, TimeUnit.SECONDS).join());
        assertEquals(ClientError.CANCELLED.wire(),
                ((ClientLink.ClientException) ended.getCause()).code());
    }

    @Test
    void aWaitThatHoldsTheControlsAsksTheSameAndEndsOnceTheyAreGivenBack() throws Exception {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        WaitRequest request = new WaitRequest("screen_open", "Shop", 10_000);
        assertEquals(link.waitFor(client, request), link.waitFor(client, request, NEVER));
        assertEquals(2, seen.size());
        assertEquals(seen.get(0), seen.get(1));

        heldBack = new CountDownLatch(1);
        CompletableFuture<Void> stopped = new CompletableFuture<>();
        CompletableFuture<?> wait = CompletableFuture.supplyAsync(
                () -> link.waitFor(client, request, stopped), threads);
        assertFalse(wait.isDone());
        stopped.complete(null);

        CompletionException ended = assertThrows(CompletionException.class,
                () -> wait.orTimeout(5, TimeUnit.SECONDS).join());
        assertEquals(ClientError.CANCELLED.wire(),
                ((ClientLink.ClientException) ended.getCause()).code());
    }

    @Test
    void stepsTooLargeForOneRequestAreNotSent() throws IOException {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        ActStep text = new ActStep.Text("a".repeat(ActStep.MAX_TEXT));

        ClientLink.ClientException refused = assertThrows(ClientLink.ClientException.class,
                () -> link.act(client, new ActRequest(UUID.randomUUID().toString(), 0, 3, false, null,
                        null, Collections.nCopies(70, text)), NEVER));

        assertEquals(ClientError.BAD_REQUEST.wire(), refused.code());
        assertEquals(List.of(), seen);
    }

    private static ActRequest request(String name) throws IOException {
        return MAPPER.readValue(fixture(name), ActRequest.class);
    }

    @Test
    void asksForStateDiagnosticsAndWaitsInTheAgreedShape() throws IOException {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        ClientLogCursor cursor = new ClientLogCursor(ID, 42);

        assertEquals("Shop", link.state(client).screen().title());
        assertEquals(cursor.toString(),
                link.diagnostics(client, DiagnosticsQuery.latest()).log().nextCursor());
        link.diagnostics(client, new DiagnosticsQuery(cursor, null, 7));
        link.diagnostics(client, new DiagnosticsQuery(null, 1766700000000L, 200));
        assertTrue(link.waitFor(client, new WaitRequest("screen_open", "Shop", 10_000)).matched());
        waited = fixture("wait-pack-failed.json");
        assertEquals(List.of("pack_failed_download"), link.waitFor(client,
                new WaitRequest("pack_loaded", null, 10_000)).waitingFor());

        String asked = " Bearer secret null ";
        assertEquals(List.of("GET /v1/state" + asked,
                "GET /v1/diagnostics?limit=50" + asked,
                "GET /v1/diagnostics?cursor=client-" + ID + ":42&limit=7" + asked,
                "GET /v1/diagnostics?since=1766700000000&limit=200" + asked,
                "POST /v1/wait" + asked + MAPPER.readTree(fixture("wait-request.json")),
                "POST /v1/wait" + asked + MAPPER.readTree(fixture("wait-pack-request.json"))),
                seen);
    }

    @Test
    void whatTheModDoesNotSupportIsRefusedWithoutAskingIt() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ClientLink.Client old = new ClientLink.Client(handshake,
                MAPPER.readValue(fixture("hello-play.json"), ClientHello.class));

        refusedAsTooOld("annotate", () -> link.screenshot(old,
                new ScreenshotRequest(1_000, "slots")));
        refusedAsTooOld("resize", () -> link.screenshot(old,
                new ScreenshotRequest(1_000, "none", 1920, 1080, null)));
        refusedAsTooOld("state", () -> link.state(old));
        refusedAsTooOld("diagnostics", () -> link.diagnostics(old, DiagnosticsQuery.latest()));
        refusedAsTooOld("wait", () -> link.waitFor(old,
                new WaitRequest("settled", null, 1_000)));
        refusedAsTooOld("wait", () -> link.waitFor(
                old, new WaitRequest("settled", null, 1_000), NEVER));
        refusedAsTooOld("act", () -> link.act(old, request("act-break-request.json"), NEVER));
        refusedAsTooOld("record", () -> link.startRecording(old, new RecordRequest(1_000)));
        refusedAsTooOld("record", () -> link.stopRecording(old, null));
        refusedAsTooOld("record", () -> link.frames(old, recordingOf(1), NEVER));
        assertEquals(List.of(), seen);

        assertEquals(18342, link.screenshot(old, new ScreenshotRequest(1_000, "none")).frame());
        assertEquals(List.of("POST /v1/screenshot Bearer secret null {\"timeoutMillis\":1000}"),
                seen);
    }

    @Test
    void sendsTheSizeToDrawExactlyAsAgreed() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ObjectNode hello = (ObjectNode) MAPPER.readTree(fixture("hello-play.json"));
        hello.putArray("features").add("screenshot").add("annotate").add("resize");
        ClientLink.Client client = new ClientLink.Client(handshake,
                MAPPER.treeToValue(hello, ClientHello.class));

        assertEquals(3, link.screenshot(client,
                new ScreenshotRequest(10_000, "none", 1920, 1080, 2)).guiScale());
        link.screenshot(client, new ScreenshotRequest(10_000, "none", null, null, 0));
        assertEquals(List.of("POST /v1/screenshot Bearer secret null "
                        + MAPPER.readTree(fixture("screenshot-resized-request.json")),
                "POST /v1/screenshot Bearer secret null "
                        + "{\"timeoutMillis\":10000,\"annotate\":\"none\",\"guiScale\":0}"), seen);
    }

    @Test
    void noRequestCarriesAFieldThatTheFeaturesOfTheFirstReleaseDoNotName() throws IOException {
        ClientLink.Client first = client(handshake(ID, mod.getAddress().getPort(), 1));
        acted = fixture("act-every-target.json");

        link.state(first);
        link.diagnostics(first, new DiagnosticsQuery(new ClientLogCursor(ID, 42), null, 7));
        link.diagnostics(first, new DiagnosticsQuery(null, 1766700000000L, 7));
        link.screenshot(first, new ScreenshotRequest(1_000, "slots"));
        link.waitFor(first, new WaitRequest("settled", null, 1_000));
        link.act(first, request("act-every-step-request.json"), NEVER);
        link.release(first.handshake(), new ActRelease(ID)).join();

        List<String> sent = new ArrayList<>();
        for (String request : seen) {
            String[] parts = request.split(" ", 6);
            URI asked = URI.create(parts[1]);
            Set<String> fields = new TreeSet<>();
            if (asked.getQuery() != null) {
                for (String parameter : asked.getQuery().split("&")) {
                    fields.add("?" + parameter.substring(0, parameter.indexOf('=')));
                }
            }
            fields(MAPPER.readTree(parts[5]), "", fields);
            sent.add((parts[0] + " " + asked.getPath() + " " + String.join(" ", fields)).strip());
        }
        assertEquals(List.of(
                "GET /v1/state",
                "GET /v1/diagnostics ?cursor ?limit",
                "GET /v1/diagnostics ?limit ?since",
                "POST /v1/screenshot annotate timeoutMillis",
                "POST /v1/wait condition timeoutMillis title",
                "POST /v1/act height holdMillis holder steps"
                        + " steps.down.key steps.down.type"
                        + " steps.look.type steps.look.x steps.look.y steps.look.z"
                        + " steps.look_block.block steps.look_block.face steps.look_block.type"
                        + " steps.look_entity.entityType steps.look_entity.radius"
                        + " steps.look_entity.type steps.look_entity.x steps.look_entity.y"
                        + " steps.look_entity.z"
                        + " steps.move.type steps.move.x steps.move.y"
                        + " steps.press.expect steps.press.expect.block"
                        + " steps.press.expect.entity steps.press.expect.face"
                        + " steps.press.expect.screen steps.press.expect.screenOpen"
                        + " steps.press.key steps.press.modifiers steps.press.ticks"
                        + " steps.press.type steps.press.until"
                        + " steps.scroll.amount steps.scroll.type"
                        + " steps.slot.key steps.slot.modifiers steps.slot.slot steps.slot.type"
                        + " steps.text.text steps.text.type"
                        + " steps.up.key steps.up.type"
                        + " steps.wait.ticks steps.wait.type"
                        + " steps.widget.index steps.widget.label steps.widget.type"
                        + " visit width",
                "DELETE /v1/act holder"), sent,
                "A mod refuses a request with a field it does not know, even when it is null. "
                        + "Send a new field only when the mod's features name it.");
    }

    private static void fields(JsonNode node, String path, Set<String> found) {
        node.fields().forEachRemaining(field -> {
            String name = path + field.getKey();
            found.add(name);
            if (field.getValue().isArray()) {
                field.getValue().forEach(step -> fields(
                        step, name + "." + step.path("type").asText() + ".", found));
            } else {
                fields(field.getValue(), name + ".", found);
            }
        });
    }

    private static void refusedAsTooOld(String feature, Executable call) {
        ClientLink.ClientException refused =
                assertThrows(ClientLink.ClientException.class, call);
        assertEquals(ClientLink.WIRE_MISMATCH, refused.code());
        assertTrue(refused.getMessage().contains("'" + feature + "'"), refused.getMessage());
        assertTrue(refused.getMessage().contains("update the client mod"), refused.getMessage());
    }

    @Test
    void givesUpOnAnAnswerWhenTheCallerSaysSo() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            ClientLink.Client client = client(
                    handshake(UUID.randomUUID().toString(), silent.getLocalPort(), 1));
            Duration within = Duration.ofMillis(200);
            long start = System.nanoTime();

            for (Executable call : List.<Executable>of(
                    () -> link.screenshot(client, new ScreenshotRequest(60_000, "none"), within),
                    () -> link.diagnostics(client, DiagnosticsQuery.latest(), within),
                    () -> link.hello(client.handshake(), within))) {
                assertEquals(ClientError.TIMEOUT.wire(),
                        assertThrows(ClientLink.ClientException.class, call).code());
            }
            assertTrue(Duration.ofNanos(System.nanoTime() - start).toSeconds() < 5);
        }
    }

    @Test
    void findsALiveClientAndAsksWithItsToken() throws IOException {
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        ClientLink.Discovery found = link.discover(WAIT);

        assertEquals(List.of(ID),
                found.clients().stream().map(c -> c.hello().instanceId()).toList());
        Screenshot shot = link.screenshot(client(handshake), new ScreenshotRequest(10_000, "none"));
        assertEquals(18342, shot.frame());
        assertEquals(List.of("GET /v1/hello Bearer secret null ",
                "POST /v1/screenshot Bearer secret null "
                        + "{\"timeoutMillis\":10000,\"annotate\":\"none\"}"), seen);
    }

    @Test
    void aModThatDoesNotSayWhetherItCutTheHudIsTakenToHaveShownAll() throws IOException {
        ClientLink.Client client = client(handshake(ID, mod.getAddress().getPort(), 1));
        ObjectNode told = (ObjectNode) MAPPER.readTree(state);
        ((ObjectNode) told.get("hud")).put("truncated", true).put("alsoNew", 1);
        state = MAPPER.writeValueAsBytes(told);
        assertTrue(link.state(client).hud().truncated());

        ((ObjectNode) told.get("hud")).remove("truncated");
        state = MAPPER.writeValueAsBytes(told);
        assertFalse(link.state(client).hud().truncated());
        assertEquals("Ready", link.state(client).hud().actionBar());
    }

    @Test
    void ignoresFieldsItDoesNotKnow() throws IOException {
        ObjectNode newer = (ObjectNode) MAPPER.readTree(hello);
        newer.put("somethingNew", true);
        ((ObjectNode) newer.get("server")).put("alsoNew", 1);
        hello = MAPPER.writeValueAsBytes(newer);
        handshake(ID, mod.getAddress().getPort(), 1);

        assertEquals(1, link.discover(WAIT).clients().size());
    }

    @Test
    void removesOnlyTheHandshakeWhoseConnectionIsRefused() throws IOException {
        int closed;
        try (ServerSocket socket = new ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))) {
            closed = socket.getLocalPort();
        }
        String gone = UUID.randomUUID().toString();
        String impostor = UUID.randomUUID().toString();
        handshake(gone, closed, 1);
        handshake(impostor, mod.getAddress().getPort(), 1);
        handshake(ID, mod.getAddress().getPort(), 1);

        ClientLink.Discovery found = link.discover(WAIT);

        assertEquals(1, found.clients().size());
        assertFalse(Files.exists(ClientHandshake.fileFor(gone)));
        assertTrue(Files.exists(ClientHandshake.fileFor(impostor)));
        assertTrue(Files.exists(ClientHandshake.fileFor(ID)));
    }

    @Test
    void keepsTheHandshakeOfAClientThatIsOnlySlow() throws IOException {
        try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            String slow = UUID.randomUUID().toString();
            handshake(slow, silent.getLocalPort(), 1);

            ClientLink.Discovery found = link.discover(Duration.ofMillis(200));

            assertTrue(found.clients().isEmpty());
            assertEquals(1, found.problems().size());
            assertTrue(Files.exists(ClientHandshake.fileFor(slow)));
        }
    }

    @Test
    void aTokenThatCannotBeSentDoesNotHideTheOtherClients() throws IOException {
        new ClientHandshake(UUID.randomUUID().toString(), mod.getAddress().getPort(),
                "broken\ntoken", 1, "0.1.0", "1.21.8").write();
        handshake(ID, mod.getAddress().getPort(), 1);

        assertEquals(1, link.discover(WAIT).clients().size());
    }

    @Test
    void keepsTheHandshakeWhenTheTokenIsRefused() throws IOException {
        status = 401;
        hello = "{\"error\":\"unauthorized\",\"message\":\"Wrong token.\"}"
                .getBytes(StandardCharsets.UTF_8);
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        assertTrue(link.discover(WAIT).clients().isEmpty());
        ClientLink.ClientException refused = assertThrows(
                ClientLink.ClientException.class, () -> link.hello(handshake, WAIT));
        assertEquals(ClientError.UNAUTHORIZED.wire(), refused.code());
        assertTrue(Files.exists(ClientHandshake.fileFor(ID)));
    }

    @Test
    void saysWhichSideToUpdateForAnotherWireVersion() throws IOException {
        handshake(ID, mod.getAddress().getPort(), 2);
        assertTrue(link.discover(WAIT).problems().get(0).contains("Update VitaminMCP"));

        ObjectNode older = (ObjectNode) MAPPER.readTree(hello);
        older.put("wire", 0);
        hello = MAPPER.writeValueAsBytes(older);
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);
        ClientLink.ClientException refused = assertThrows(
                ClientLink.ClientException.class, () -> link.hello(handshake, WAIT));
        assertEquals(ClientLink.WIRE_MISMATCH, refused.code());
        assertTrue(refused.getMessage().contains("Update the client mod"), refused.getMessage());
    }

    @Test
    void carriesTheModsErrorCodeAndSentence() throws IOException {
        status = 403;
        screenshot = fixture("error-server-not-allowed.json");
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        ClientLink.ClientException refused = assertThrows(ClientLink.ClientException.class,
                () -> link.screenshot(client(handshake), new ScreenshotRequest(1_000, "none")));

        assertEquals(ClientError.SERVER_NOT_ALLOWED.wire(), refused.code());
        assertEquals(MAPPER.readTree(screenshot).path("message").asText(), refused.getMessage());

        status = 409;
        screenshot = fixture("error-timeout.json");
        assertEquals(ClientError.TIMEOUT.wire(), assertThrows(ClientLink.ClientException.class,
                () -> link.screenshot(client(handshake), new ScreenshotRequest(1_000, "none"))).code());
    }

    @Test
    void readsAPictureLongerThanJacksonsDefaultStringLimit() throws IOException {
        ObjectNode body = (ObjectNode) MAPPER.readTree(screenshot);
        String png = "A".repeat(21_000_000);
        body.put("png", png);
        screenshot = MAPPER.writeValueAsBytes(body);
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        assertEquals(png.length(), link.screenshot(client(handshake),
                new ScreenshotRequest(1_000, "none")).png().length());
    }

    @Test
    void cutsOffAHelloOver64KiB() throws IOException {
        ObjectNode body = (ObjectNode) MAPPER.readTree(hello);
        body.put("padding", "x".repeat(ClientLink.MAX_HELLO_BYTES));
        hello = MAPPER.writeValueAsBytes(body);
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        ClientLink.ClientException refused = assertThrows(
                ClientLink.ClientException.class, () -> link.hello(handshake, WAIT));

        assertEquals(ClientError.TOO_LARGE.wire(), refused.code());
        assertTrue(link.discover(WAIT).clients().isEmpty());
    }

    @Test
    void onlyAPlainRefusalCountsAsRefused() {
        assertTrue(ClientLink.isRefusal(new ConnectException("Connection refused: getsockopt")));
        assertTrue(ClientLink.isRefusal(new ConnectException("Connection refused")));
        for (IOException other : List.of(new ConnectException(), new ConnectException(
                "Connection timed out"), new BindException("Address already in use"),
                new SocketException("Permission denied: connect"),
                new SocketException("No buffer space available"),
                new SocketTimeoutException("Connect timed out"))) {
            assertFalse(ClientLink.isRefusal(other), other.toString());
        }
    }

    @Test
    void saysWhyAClientThatAnswersBadlyIsNotUsable() throws IOException {
        handshake(ID, mod.getAddress().getPort(), 1);
        status = 401;
        hello = "{\"error\":\"unauthorized\",\"message\":\"Wrong token.\"}"
                .getBytes(StandardCharsets.UTF_8);
        assertEquals(List.of(ID + ": unauthorized, Wrong token."),
                link.discover(WAIT).problems());

        status = 500;
        hello = "{}".getBytes(StandardCharsets.UTF_8);
        assertTrue(link.discover(WAIT).problems().get(0).contains("HTTP 500"));

        status = 200;
        hello = "nonsense".getBytes(StandardCharsets.UTF_8);
        assertTrue(link.discover(WAIT).problems().get(0).contains("cannot read"));
    }

    @Test
    void runningOutOfMemoryIsReportedAsTooLargeAnImage() {
        for (Throwable failure : List.of(new OutOfMemoryError(),
                new IOException("wrapped", new OutOfMemoryError()))) {
            assertEquals(ClientError.IMAGE_TOO_LARGE.wire(),
                    ClientLink.failure(failure, WAIT).code());
        }
        assertEquals(ClientLink.NO_CLIENT,
                ClientLink.failure(new IOException("reset"), WAIT).code());
    }

    @Test
    void cutsOffAnAnswerOverTheLimit() throws IOException {
        screenshot = new byte[ClientWire.MAX_RESPONSE_BYTES + 1];
        ClientHandshake handshake = handshake(ID, mod.getAddress().getPort(), 1);

        ClientLink.ClientException refused = assertThrows(ClientLink.ClientException.class,
                () -> link.screenshot(client(handshake), new ScreenshotRequest(1_000, "none")));

        assertEquals(ClientError.IMAGE_TOO_LARGE.wire(), refused.code());
        assertTrue(refused.getMessage().contains("Make the game window smaller."), refused.getMessage());
    }

    @Test
    void anImageThatIsTooLargeSaysWhichSizeToChange() throws IOException {
        screenshot = new byte[ClientWire.MAX_RESPONSE_BYTES + 1];
        ObjectNode hello = (ObjectNode) MAPPER.readTree(fixture("hello-play.json"));
        hello.putArray("features").add("screenshot").add("annotate").add("resize");
        ClientLink.Client client = new ClientLink.Client(
                handshake(ID, mod.getAddress().getPort(), 1),
                MAPPER.treeToValue(hello, ClientHello.class));

        String sized = assertThrows(ClientLink.ClientException.class, () -> link.screenshot(client,
                new ScreenshotRequest(1_000, "none", 3840, 2160, null))).getMessage();
        assertTrue(sized.contains("Ask for a smaller width and height."), sized);
        String scaled = assertThrows(ClientLink.ClientException.class, () -> link.screenshot(client,
                new ScreenshotRequest(1_000, "none", null, null, 1))).getMessage();
        assertTrue(scaled.contains("Make the game window smaller."), scaled);
    }

    private static <T> void roundTrip(String name, Class<T> type) throws IOException {
        T value = MAPPER.readValue(fixture(name), type);
        ObjectNode written = (ObjectNode) MAPPER.readTree(MAPPER.writeValueAsBytes(value));
        if (value instanceof ScreenshotRequest) {
            written.properties().removeIf(field -> field.getValue().isNull());
        }
        if (value instanceof ClientState state && state.window() == null) {
            written.remove("window");
        }
        assertEquals(MAPPER.readTree(fixture(name)), written, name);
    }

    private static byte[] fixture(String name) throws IOException {
        return Files.readAllBytes(FIXTURES.resolve(name));
    }

    private static ClientLink.Client client(ClientHandshake handshake) throws IOException {
        ObjectNode hello = (ObjectNode) MAPPER.readTree(fixture("hello-play.json"));
        hello.putArray("features").add("screenshot").add("annotate").add("state")
                .add("diagnostics").add("wait").add("act");
        return new ClientLink.Client(handshake, MAPPER.treeToValue(hello, ClientHello.class));
    }

    private static ClientHandshake handshake(String id, int port, int wire) throws IOException {
        ClientHandshake handshake = new ClientHandshake(id, port, "secret", wire, "0.1.0",
                "1.21.8");
        handshake.write();
        return handshake;
    }

    private void answer(HttpExchange exchange, byte[] body) throws IOException {
        answer(exchange, body, new CountDownLatch(0));
    }

    private void answer(HttpExchange exchange, byte[] body, CountDownLatch when)
            throws IOException {
        try (exchange) {
            synchronized (seen) {
                seen.add(exchange.getRequestMethod() + " " + exchange.getRequestURI()
                        + " " + exchange.getRequestHeaders().getFirst("Authorization")
                        + " " + exchange.getRequestHeaders().getFirst("Origin")
                        + " " + new String(exchange.getRequestBody().readAllBytes(),
                                StandardCharsets.UTF_8));
            }
            when.await();
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
