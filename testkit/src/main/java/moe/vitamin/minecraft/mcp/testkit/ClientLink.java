package moe.vitamin.minecraft.mcp.testkit;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import moe.vitamin.minecraft.mcp.contract.client.ActFailure;
import moe.vitamin.minecraft.mcp.contract.client.ActRelease;
import moe.vitamin.minecraft.mcp.contract.client.ActRequest;
import moe.vitamin.minecraft.mcp.contract.client.ActResult;
import moe.vitamin.minecraft.mcp.contract.client.ActStep;
import moe.vitamin.minecraft.mcp.contract.client.ClientDiagnostics;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientHello;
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

public final class ClientLink implements AutoCloseable {

    public static final String WIRE_MISMATCH = "wire_mismatch";
    public static final String NO_CLIENT = "no_client";

    static final int MAX_HELLO_BYTES = 64 * 1024;

    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
            .streamReadConstraints(StreamReadConstraints.builder()
                    .maxStringLength(ClientWire.MAX_RESPONSE_BYTES)
                    .build())
            .build())
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .addMixIn(ActStep.class, NamedStep.class)
            .addMixIn(ActRequest.class, JoiningOnlyWhenItIs.class)
            .addMixIn(ScreenshotRequest.class, SizeOnlyWhenAskedFor.class);

    private static final Duration PROBE_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration ANSWER_MARGIN = Duration.ofSeconds(15);
    private static final Duration ACT_TIMEOUT =
            Duration.ofMillis(ActRequest.MAX_MILLIS).plusSeconds(15);
    private static final Duration RELEASE_TIMEOUT = Duration.ofSeconds(7);
    private static final int CONFIRM_MILLIS = 3_000;
    private static final String NEVER_THAT_BIG = "An answer of this kind is never that big.";

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .proxy(HttpClient.Builder.NO_PROXY)
            .build();

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = ActStep.Press.class, name = ActStep.Press.TYPE),
        @JsonSubTypes.Type(value = ActStep.Down.class, name = ActStep.Down.TYPE),
        @JsonSubTypes.Type(value = ActStep.Up.class, name = ActStep.Up.TYPE),
        @JsonSubTypes.Type(value = ActStep.Move.class, name = ActStep.Move.TYPE),
        @JsonSubTypes.Type(value = ActStep.Scroll.class, name = ActStep.Scroll.TYPE),
        @JsonSubTypes.Type(value = ActStep.Text.class, name = ActStep.Text.TYPE),
        @JsonSubTypes.Type(value = ActStep.Wait.class, name = ActStep.Wait.TYPE),
        @JsonSubTypes.Type(value = ActStep.Slot.class, name = ActStep.Slot.TYPE),
        @JsonSubTypes.Type(value = ActStep.Widget.class, name = ActStep.Widget.TYPE),
        @JsonSubTypes.Type(value = ActStep.Look.class, name = ActStep.Look.TYPE),
        @JsonSubTypes.Type(value = ActStep.LookBlock.class, name = ActStep.LookBlock.TYPE),
        @JsonSubTypes.Type(value = ActStep.LookEntity.class, name = ActStep.LookEntity.TYPE),
        @JsonSubTypes.Type(value = ActStep.ProxyCommand.class, name = ActStep.ProxyCommand.TYPE)})
    interface NamedStep {
    }

    interface JoiningOnlyWhenItIs {

        @JsonInclude(JsonInclude.Include.NON_DEFAULT)
        boolean joining();
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    interface SizeOnlyWhenAskedFor {
    }

    public record Client(ClientHandshake handshake, ClientHello hello) {
    }

    public interface Frames extends AutoCloseable {

        RecordedFrame next();

        @Override
        void close();
    }

    public record Discovery(
            List<Client> clients, List<String> problems, List<String> unanswered, String blocked) {

        public Discovery {
            clients = List.copyOf(clients);
            problems = List.copyOf(problems);
            unanswered = List.copyOf(unanswered);
        }
    }

    public Discovery discover(Duration wait) {
        String blocked = blocked();
        if (blocked != null) {
            return new Discovery(List.of(), List.of(), List.of(), blocked);
        }
        List<ClientHandshake> handshakes = ClientHandshake.readAll();
        List<CompletableFuture<ClientHello>> probes = new ArrayList<>();
        for (ClientHandshake handshake : handshakes) {
            probes.add(probe(handshake));
        }

        List<Client> clients = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        List<String> unanswered = new ArrayList<>();
        long deadline = System.nanoTime() + wait.toNanos();
        for (int i = 0; i < handshakes.size(); i++) {
            ClientHandshake handshake = handshakes.get(i);
            try {
                ClientHello hello = probes.get(i)
                        .get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                if (handshake.instanceId().equals(hello.instanceId())) {
                    clients.add(new Client(handshake, hello));
                }
            } catch (TimeoutException e) {
                unanswered.add(handshake.instanceId());
                problems.add(handshake.instanceId() + " did not answer within "
                        + wait.toMillis() + " ms");
            } catch (ExecutionException e) {
                if (Files.exists(ClientHandshake.fileFor(handshake.instanceId()))) {
                    if (e.getCause() instanceof HttpTimeoutException) {
                        unanswered.add(handshake.instanceId());
                    }
                    ClientException failure = failure(e.getCause(), PROBE_TIMEOUT);
                    problems.add(handshake.instanceId() + ": "
                            + (WIRE_MISMATCH.equals(failure.code())
                                    ? "" : failure.code() + ", ")
                            + failure.getMessage());
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ClientException(ClientError.INTERNAL.wire(),
                        "Interrupted looking for clients", e);
            }
        }
        return new Discovery(clients, problems, unanswered, null);
    }

    @SuppressWarnings("try")
    private static String blocked() {
        Path directory = ClientHandshake.directory();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
            return null;
        } catch (AccessDeniedException e) {
            return "This MCP server is not permitted to read " + directory + ", so it cannot "
                    + "tell whether a game is running. That folder belongs to the user running "
                    + "the game: run this server as the same user. A Windows service running as "
                    + "another account cannot read it.";
        } catch (IOException e) {
            return null;
        }
    }

    public ClientHello hello(ClientHandshake handshake, Duration within) {
        ClientHello hello = await(probe(handshake), within);
        if (!handshake.instanceId().equals(hello.instanceId())) {
            throw new ClientException(NO_CLIENT, "Another client now answers on that port.");
        }
        return hello;
    }

    public Screenshot screenshot(Client client, ScreenshotRequest request) {
        return screenshot(client, request,
                Duration.ofMillis(request.timeoutMillis()).plus(ANSWER_MARGIN));
    }

    public Screenshot screenshot(Client client, ScreenshotRequest request, Duration within) {
        requireFeature(client, ClientHello.FEATURE_SCREENSHOT);
        if (!ScreenshotRequest.ANNOTATE_NONE.equals(request.annotate())) {
            requireFeature(client, ClientHello.FEATURE_ANNOTATE);
        }
        if (request.resized()) {
            requireFeature(client, ClientHello.FEATURE_RESIZE);
        }
        Object known = client.hello().features().contains(ClientHello.FEATURE_ANNOTATE)
                ? request
                : Map.of("timeoutMillis", request.timeoutMillis());
        return post(client, ClientWire.SCREENSHOT, known, within, ClientError.IMAGE_TOO_LARGE,
                request.width() != null ? "Ask for a smaller width and height."
                        : "Make the game window smaller.", Screenshot.class);
    }

    public ClientState state(Client client) {
        requireFeature(client, ClientHello.FEATURE_STATE);
        return get(client, ClientWire.STATE, ANSWER_MARGIN, ClientState.class);
    }

    public ClientDiagnostics diagnostics(Client client, DiagnosticsQuery query) {
        return diagnostics(client, query, ANSWER_MARGIN);
    }

    public ClientDiagnostics diagnostics(Client client, DiagnosticsQuery query, Duration within) {
        requireFeature(client, ClientHello.FEATURE_DIAGNOSTICS);
        String from = query.cursor() != null ? "cursor=" + query.cursor() + "&"
                : query.since() != null ? "since=" + query.since() + "&" : "";
        return get(client, ClientWire.DIAGNOSTICS + "?" + from + "limit=" + query.limit(),
                within, ClientDiagnostics.class);
    }

    public WaitReply waitFor(Client client, WaitRequest request) {
        requireFeature(client, ClientHello.FEATURE_WAIT);
        return post(client, ClientWire.WAIT, request,
                Duration.ofMillis(request.timeoutMillis()).plus(ANSWER_MARGIN),
                ClientError.TOO_LARGE, NEVER_THAT_BIG, WaitReply.class);
    }

    public WaitReply waitFor(
            Client client, WaitRequest request, CompletableFuture<Void> stopped) {
        requireFeature(client, ClientHello.FEATURE_WAIT);
        return controlling(client, ClientWire.WAIT, json(request),
                Duration.ofMillis(request.timeoutMillis()).plus(ANSWER_MARGIN), stopped,
                WaitReply.class);
    }

    public ActResult act(Client client, ActRequest request, CompletableFuture<Void> stopped) {
        requireFeature(client, ClientHello.FEATURE_ACT);
        if (request.joining()) {
            requireFeature(client, ClientHello.FEATURE_ACT_JOINING);
        }
        if (request.steps().stream().anyMatch(ActStep.ProxyCommand.class::isInstance)) {
            requireFeature(client, ClientHello.FEATURE_PROXY_COMMAND);
        }
        String json = json(request);
        if (json.getBytes(StandardCharsets.UTF_8).length > ClientWire.MAX_REQUEST_BYTES) {
            throw new ClientException(ClientError.BAD_REQUEST.wire(), "The steps are over "
                    + ClientWire.MAX_REQUEST_BYTES / 1024 + " KiB together. Split them over "
                    + "several calls.");
        }
        return controlling(client, ClientWire.ACT, json, ACT_TIMEOUT, stopped, ActResult.class);
    }

    public RejoinReply rejoin(
            Client client, RejoinRequest request, CompletableFuture<Void> stopped) {
        requireFeature(client, ClientHello.FEATURE_REJOIN);
        return controlling(client, ClientWire.REJOIN, json(request),
                Duration.ofMillis(request.timeoutMillis()).plus(ANSWER_MARGIN), stopped,
                RejoinReply.class);
    }

    public Recording startRecording(Client client, RecordRequest request) {
        requireFeature(client, ClientHello.FEATURE_RECORD);
        return post(client, ClientWire.RECORD, request, ANSWER_MARGIN, ClientError.TOO_LARGE,
                NEVER_THAT_BIG, Recording.class);
    }

    public Recording stopRecording(Client client, String recording) {
        requireFeature(client, ClientHello.FEATURE_RECORD);
        HttpRequest delete = request(client.handshake(),
                ClientWire.RECORD + (recording == null ? "" : named(recording)),
                ANSWER_MARGIN).DELETE().build();
        return await(recordingStopped(delete).exceptionallyCompose(failure -> brokenOff(failure)
                ? recordingStopped(delete)
                : CompletableFuture.failedFuture(failure)), ANSWER_MARGIN);
    }

    public CompletableFuture<Void> endRecording(ClientHandshake client, String recording) {
        return recordingStopped(request(client, ClientWire.RECORD + named(recording),
                ANSWER_MARGIN).DELETE().build()).handle((ended, failure) -> null);
    }

    private CompletableFuture<Recording> recordingStopped(HttpRequest delete) {
        return http.sendAsync(delete, info -> new Capped(
                        ClientWire.MAX_RESPONSE_BYTES, ClientError.TOO_LARGE, NEVER_THAT_BIG))
                .thenApply(response -> read(response, Recording.class));
    }

    private static String named(String recording) {
        return "?recording=" + URLEncoder.encode(recording, StandardCharsets.UTF_8);
    }

    public Frames frames(Client client, Recording recording, CompletableFuture<Void> stopped) {
        return frames(client, recording, stopped, ANSWER_MARGIN);
    }

    Frames frames(Client client, Recording recording, CompletableFuture<Void> stopped,
            Duration eachWithin) {
        requireFeature(client, ClientHello.FEATURE_RECORD);
        HttpRequest get = request(client.handshake(),
                ClientWire.RECORD_FRAMES + named(recording.id())).GET().build();
        HttpResponse<InputStream> response = await(http.sendAsync(get,
                info -> info.statusCode() == 200
                        ? HttpResponse.BodySubscribers.ofInputStream()
                        : HttpResponse.BodySubscribers.mapping(
                                new Capped(ClientWire.MAX_RESPONSE_BYTES, ClientError.TOO_LARGE,
                                        NEVER_THAT_BIG), ByteArrayInputStream::new)), eachWithin);
        if (response.statusCode() != 200) {
            try (InputStream refusal = response.body()) {
                throw refused(response.statusCode(), refusal.readAllBytes());
            } catch (IOException e) {
                throw unreadable(response.statusCode(), e);
            }
        }
        FrameStream frames = new FrameStream(response.body(), recording.frames(), eachWithin);
        stopped.thenRun(frames::stop);
        return frames;
    }

    private <T> T controlling(Client client, String path, String json, Duration within,
            CompletableFuture<Void> stopped, Class<T> type) {
        CompletableFuture<T> answer = http.sendAsync(
                        posting(client, path, json, within), info -> new Capped(
                                ClientWire.MAX_RESPONSE_BYTES, ClientError.TOO_LARGE,
                                NEVER_THAT_BIG))
                .thenApply(response -> read(response, type));
        stopped.thenRun(() -> answer.completeExceptionally(new ClientException(
                ClientError.CANCELLED.wire(), "The controls were given back.")));
        return await(answer, within);
    }

    public CompletableFuture<Void> release(ClientHandshake client, ActRelease release) {
        HttpRequest delete = request(client, ClientWire.ACT, RELEASE_TIMEOUT)
                .header("Content-Type", "application/json; charset=utf-8")
                .method("DELETE", HttpRequest.BodyPublishers.ofString(json(release)))
                .build();
        return released(delete).exceptionallyCompose(failure -> brokenOff(failure)
                ? released(delete)
                : CompletableFuture.failedFuture(failure(failure, RELEASE_TIMEOUT)));
    }

    private CompletableFuture<Void> released(HttpRequest delete) {
        return http.sendAsync(delete, info -> new Capped(
                        ClientWire.MAX_RESPONSE_BYTES, ClientError.TOO_LARGE, NEVER_THAT_BIG))
                .thenAccept(response -> read(response, JsonNode.class));
    }

    private static boolean brokenOff(Throwable failure) {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        return cause instanceof IOException && !(cause instanceof HttpTimeoutException);
    }

    private <T> T get(Client client, String path, Duration within, Class<T> type) {
        return send(request(client.handshake(), path, within).GET().build(), within,
                ClientError.TOO_LARGE, NEVER_THAT_BIG, type);
    }

    private <T> T post(Client client, String path, Object body, Duration within,
            ClientError tooLarge, String advice, Class<T> type) {
        return send(posting(client, path, json(body), within), within, tooLarge, advice, type);
    }

    private static HttpRequest posting(Client client, String path, String json, Duration within) {
        return request(client.handshake(), path, within)
                .header("Content-Type", "application/json; charset=utf-8")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
    }

    private static String json(Object body) {
        try {
            return MAPPER.writeValueAsString(body);
        } catch (IOException e) {
            throw new ClientException(ClientError.INTERNAL.wire(), e.getMessage(), e);
        }
    }

    private <T> T send(HttpRequest request, Duration within, ClientError tooLarge, String advice,
            Class<T> type) {
        return await(http.sendAsync(request, info -> new Capped(
                        ClientWire.MAX_RESPONSE_BYTES, tooLarge, advice))
                .thenApply(response -> read(response, type)), within);
    }

    private static void requireFeature(Client client, String feature) {
        requireWire(client.handshake().wire());
        if (!client.hello().features().contains(feature)) {
            throw new ClientException(WIRE_MISMATCH, "The client mod in that game (version "
                    + client.hello().modVersion() + ") does not support '" + feature
                    + "'. Ask the user to update the client mod and restart the game.");
        }
    }

    @Override
    public void close() {
        http.shutdownNow();
    }

    private CompletableFuture<ClientHello> probe(ClientHandshake handshake) {
        HttpRequest get;
        try {
            get = request(handshake, ClientWire.HELLO, PROBE_TIMEOUT).GET().build();
        } catch (IllegalArgumentException e) {
            return CompletableFuture.failedFuture(new ClientException(
                    ClientError.BAD_REQUEST.wire(), "The handshake's token cannot be sent", e));
        }
        return http.sendAsync(get, info -> new Capped(MAX_HELLO_BYTES, ClientError.TOO_LARGE,
                        "A hello is never that big."))
                .thenApply(response -> {
                    if (response.statusCode() == 200) {
                        requireWire(wireOf(response.body()));
                    }
                    requireWire(handshake.wire());
                    return read(response, ClientHello.class);
                })
                .whenComplete((hello, failure) -> {
                    if (connectFailed(failure) && refused(handshake.port())) {
                        forget(handshake);
                    }
                });
    }

    private static boolean connectFailed(Throwable failure) {
        Throwable cause = failure instanceof CompletionException ? failure.getCause() : failure;
        return cause instanceof ConnectException;
    }

    private static boolean refused(int port) {
        try (Socket socket = new Socket(Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress("127.0.0.1", port), CONFIRM_MILLIS);
            return false;
        } catch (IOException e) {
            return isRefusal(e);
        }
    }

    static boolean isRefusal(IOException failure) {
        return failure instanceof ConnectException
                && String.valueOf(failure.getMessage()).startsWith("Connection refused");
    }

    private static void forget(ClientHandshake handshake) {
        try {
            ClientHandshake.remove(handshake.instanceId());
        } catch (IOException e) {
            System.err.println("VitaminMCP could not remove a stale client handshake: " + e);
        }
    }

    private static HttpRequest.Builder request(
            ClientHandshake handshake, String path, Duration timeout) {
        return request(handshake, path).timeout(timeout);
    }

    private static HttpRequest.Builder request(ClientHandshake handshake, String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + handshake.port() + path))
                .header("Authorization", "Bearer " + handshake.token());
    }

    private static <T> T await(CompletableFuture<T> future, Duration timeout) {
        try {
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new ClientException(ClientError.TIMEOUT.wire(), "The client did not answer "
                    + "within " + timeout.toMillis() + " ms. Is the game frozen or loading?", e);
        } catch (ExecutionException e) {
            throw failure(e.getCause(), timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ClientException(ClientError.INTERNAL.wire(), "Interrupted", e);
        }
    }

    static ClientException failure(Throwable thrown, Duration timeout) {
        for (Throwable cause = thrown; cause != null; cause = cause.getCause()) {
            if (cause instanceof ClientException known) {
                return known;
            }
            if (cause instanceof OutOfMemoryError) {
                return outOfMemory(cause);
            }
        }
        Throwable cause = thrown;
        while (cause instanceof CompletionException && cause.getCause() != null) {
            cause = cause.getCause();
        }
        if (cause instanceof HttpTimeoutException) {
            return new ClientException(ClientError.TIMEOUT.wire(), "The client did not answer "
                    + "within " + timeout.toMillis() + " ms. Is the game frozen or loading?",
                    cause);
        }
        return new ClientException(NO_CLIENT, "Could not talk to the client (" + cause
                + "). Check that the game is still running.", cause);
    }

    private static ClientException outOfMemory(Throwable cause) {
        return new ClientException(ClientError.IMAGE_TOO_LARGE.wire(), "This MCP server ran out "
                + "of memory reading the screenshot. Make the game window smaller.", cause);
    }

    private static int wireOf(byte[] body) {
        try {
            return MAPPER.readTree(body).path("wire").asInt(0);
        } catch (IOException e) {
            return ClientWire.VERSION;
        }
    }

    private static void requireWire(int wire) {
        if (wire == ClientWire.VERSION) {
            return;
        }
        throw new ClientException(WIRE_MISMATCH, "The client mod speaks wire " + wire
                + " and this server speaks " + ClientWire.VERSION + ". Update "
                + (wire > ClientWire.VERSION ? "VitaminMCP (this MCP server)" : "the client mod")
                + ".");
    }

    private static <T> T read(HttpResponse<byte[]> response, Class<T> type) {
        try {
            if (response.statusCode() != 200) {
                throw refused(response.statusCode(), response.body());
            }
            T value = MAPPER.readValue(response.body(), type);
            if (value == null) {
                throw new ClientException(ClientError.INTERNAL.wire(),
                        "The client answered nothing");
            }
            return value;
        } catch (IOException e) {
            throw unreadable(response.statusCode(), e);
        }
    }

    private static ClientException refused(int status, byte[] body) throws IOException {
        JsonNode error = MAPPER.readTree(body);
        String code = error == null ? "" : error.path("error").asText("");
        return new ClientException(
                code.isEmpty() ? ClientError.INTERNAL.wire() : code,
                code.isEmpty()
                        ? "The client returned HTTP " + status
                        : error.path("message").asText(""),
                doneBefore(error));
    }

    private static ClientException unreadable(int status, IOException cause) {
        return new ClientException(ClientError.INTERNAL.wire(), "The client answered HTTP "
                + status + " with a body this server cannot read", cause);
    }

    private static ActFailure doneBefore(JsonNode error) {
        if (error == null || !error.path("results").isArray()) {
            return null;
        }
        try {
            return MAPPER.treeToValue(error, ActFailure.class);
        } catch (IOException e) {
            return null;
        }
    }

    public static final class ClientException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private final String code;
        private final transient ActFailure act;

        public ClientException(String code, String message) {
            this(code, message, (ActFailure) null);
        }

        ClientException(String code, String message, ActFailure act) {
            super(message);
            this.code = code;
            this.act = act;
        }

        ClientException(String code, String message, Throwable cause) {
            super(message, cause);
            this.code = code;
            this.act = null;
        }

        public String code() {
            return code;
        }

        public ActFailure act() {
            return act;
        }
    }

    private static final class FrameStream implements Frames {

        private final DataInputStream in;
        private final int expected;
        private final Duration eachWithin;
        private volatile boolean stopped;
        private int read;

        FrameStream(InputStream in, int expected, Duration eachWithin) {
            this.in = new DataInputStream(in);
            this.expected = expected;
            this.eachWithin = eachWithin;
        }

        @Override
        public RecordedFrame next() {
            CompletableFuture<Void> late = new CompletableFuture<>();
            late.completeOnTimeout(null, eachWithin.toMillis(), TimeUnit.MILLISECONDS)
                    .thenRun(this::close);
            try {
                RecordedFrame frame = RecordedFrame.read(in);
                if (frame != null) {
                    read++;
                } else if (read != expected) {
                    throw new EOFException("the stream ended");
                }
                return frame;
            } catch (IOException e) {
                throw stopped
                        ? new ClientException(ClientError.CANCELLED.wire(),
                                "Reading the recording was cancelled.", e)
                        : new ClientException(late.isDone()
                                        ? ClientError.TIMEOUT.wire() : NO_CLIENT,
                                "The recording broke off after " + read + " of " + expected
                                        + " frames (" + (late.isDone() ? "the client sent nothing "
                                                + "for " + eachWithin.toMillis() + " ms" : e)
                                        + "). That game keeps the recording for "
                                        + Recording.KEPT_MINUTES + " minutes, or until a new one "
                                        + "starts, so it can be read again.", e);
            } finally {
                late.cancel(false);
            }
        }

        private void stop() {
            stopped = true;
            close();
        }

        @Override
        public void close() {
            try {
                in.close();
            } catch (IOException e) {
                System.err.println("VitaminMCP could not close a recording: " + e);
            }
        }
    }

    private static final class Capped implements HttpResponse.BodySubscriber<byte[]> {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final int limit;
        private final ClientError over;
        private final String advice;
        private Flow.Subscription subscription;

        Capped(int limit, ClientError over, String advice) {
            this.limit = limit;
            this.over = over;
            this.advice = advice;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return body;
        }

        @Override
        public void onSubscribe(Flow.Subscription incoming) {
            subscription = incoming;
            incoming.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (body.isDone()) {
                    return;
                }
                if (bytes.size() + (long) buffer.remaining() > limit) {
                    subscription.cancel();
                    body.completeExceptionally(new ClientException(over.wire(),
                            "The client's answer is over " + limit / 1024 + " KiB. " + advice));
                    return;
                }
                try {
                    byte[] chunk = new byte[buffer.remaining()];
                    buffer.get(chunk);
                    bytes.write(chunk, 0, chunk.length);
                } catch (OutOfMemoryError e) {
                    subscription.cancel();
                    body.completeExceptionally(outOfMemory(e));
                    return;
                }
            }
        }

        @Override
        public void onError(Throwable failure) {
            body.completeExceptionally(failure);
        }

        @Override
        public void onComplete() {
            try {
                body.complete(bytes.toByteArray());
            } catch (OutOfMemoryError e) {
                body.completeExceptionally(outOfMemory(e));
            }
        }
    }
}
