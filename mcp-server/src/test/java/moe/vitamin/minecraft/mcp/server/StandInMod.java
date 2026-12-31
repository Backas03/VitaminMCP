package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientHandshake;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;

final class StandInMod implements AutoCloseable {

    static final String FIRST = "6f0f3f0e-6f7b-4a3e-9a53-0c1f6a2f9d11";
    static final String SECOND = "6f1a0000-0000-4000-8000-000000000002";
    static final int WIDTH = 1920;
    static final int HEIGHT = 1080;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Path FIXTURES = Path.of("..", "contract", "src", "test", "resources",
            "client-wire");

    final ObjectNode hello = fixture("hello-play");
    final ObjectNode state = fixture("state-container");
    final ObjectNode diagnostics = fixture("diagnostics-broken-packs");
    final ObjectNode screenshot = fixture("screenshot-slots");
    final ObjectNode wait = fixture("wait-matched");
    final ObjectNode rejoined = fixture("rejoin-joined");
    final ObjectNode recordingRunning = fixture("recording-running");
    final ObjectNode recordingEnded = fixture("recording-ended");
    final List<String> requests = Collections.synchronizedList(new ArrayList<>());
    volatile Consumer<String> during = path -> { };
    volatile Set<String> silent = Set.of();
    volatile long visitsBehind;
    volatile String refusal;
    volatile ObjectNode acted;
    volatile ObjectNode actFailure;
    volatile ObjectNode rejoinFailure;
    volatile boolean actsUntilStopped;
    volatile boolean hangsUpOnAct;
    volatile boolean actIsSilent;
    volatile boolean recordingRuns;
    volatile boolean recordingKept;
    volatile ObjectNode recordFailure;
    volatile byte[] frames = {};
    volatile int framesSent = Integer.MAX_VALUE;
    final Semaphore released = new Semaphore(0);
    final BlockingQueue<Integer> actStatuses = new LinkedBlockingQueue<>();
    private final Map<String, CompletableFuture<Void>> ended = new ConcurrentHashMap<>();

    private final CountDownLatch closed = new CountDownLatch(1);
    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "stand-in-mod");
        thread.setDaemon(true);
        return thread;
    });

    StandInMod(String id) throws IOException {
        hello.put("instanceId", id);
        hello.putArray("features").add("screenshot").add("annotate").add("state")
                .add("diagnostics").add("wait").add("act").add("resize").add("act_joining");
        shows(WIDTH, HEIGHT);

        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setExecutor(threads);
        server.createContext(ClientWire.HELLO, exchange -> answer(exchange, hello));
        server.createContext(ClientWire.STATE, exchange -> answer(exchange, state));
        server.createContext(ClientWire.DIAGNOSTICS, exchange -> answer(exchange, diagnostics));
        server.createContext(ClientWire.SCREENSHOT, exchange -> answer(exchange, screenshot));
        server.createContext(ClientWire.WAIT, exchange -> answer(exchange, wait));
        server.createContext(ClientWire.REJOIN, exchange -> answer(exchange, rejoined));
        server.createContext(ClientWire.ACT, this::act);
        server.createContext(ClientWire.RECORD, this::record);
        server.createContext(ClientWire.RECORD_FRAMES, this::frames);
        server.start();
        new ClientHandshake(id, server.getAddress().getPort(), "secret", ClientWire.VERSION,
                "0.1.0", "1.21.8").write();
    }

    void shows(int width, int height) throws IOException {
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", png);
        screenshot.put("png", Base64.getEncoder().encodeToString(png.toByteArray()))
                .put("width", width).put("height", height);
    }

    StandInMod knowingProxies() {
        ((ArrayNode) hello.path("features")).add("proxy_command").add("rejoin");
        return this;
    }

    StandInMod filming(int width, int height, long millis, List<RecordedFrame> film)
            throws IOException {
        ((ArrayNode) hello.path("features")).add("record");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (RecordedFrame frame : film) {
            frame.write(new DataOutputStream(bytes));
        }
        frames = bytes.toByteArray();
        for (ObjectNode recording : List.of(recordingRunning, recordingEnded)) {
            recording.put("width", width).put("height", height);
        }
        recordingEnded.put("millis", millis).put("frames", film.size()).put("bytes", bytes.size());
        return this;
    }

    void leavesTheServer() {
        hello.put("phase", "title").putNull("player").putNull("server");
    }

    private void record(HttpExchange exchange) throws IOException {
        try (exchange) {
            String asked = new String(
                    exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add((exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                    + asked).strip());
            during.accept(ClientWire.RECORD);
            boolean starts = "POST".equals(exchange.getRequestMethod());
            if (recordFailure != null) {
                send(exchange, status(recordFailure), recordFailure);
            } else if (starts && recordingRuns) {
                send(exchange, 409, failure("busy", "This game is being recorded already."));
            } else if (!starts && (!recordingKept
                    || exchange.getRequestURI().getQuery() != null && !isNamed(exchange))) {
                send(exchange, 409, fixture("error-not-recording"));
            } else {
                recordingRuns = starts;
                recordingKept = true;
                send(exchange, 200, starts ? recordingRunning : recordingEnded);
            }
        }
    }

    private boolean isNamed(HttpExchange exchange) {
        return ("recording=" + recordingEnded.path("id").asText())
                .equals(exchange.getRequestURI().getQuery());
    }

    private void frames(HttpExchange exchange) throws IOException {
        try (exchange) {
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI());
            during.accept(ClientWire.RECORD_FRAMES);
            if (!recordingKept || !isNamed(exchange)) {
                send(exchange, 409, fixture("error-not-recording"));
                return;
            }
            exchange.sendResponseHeaders(200, frames.length);
            exchange.getResponseBody().write(
                    frames, 0, Math.min(framesSent, frames.length));
            exchange.getResponseBody().flush();
            if (silent.contains(ClientWire.RECORD_FRAMES)) {
                closed.await();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static ObjectNode fixture(String name) {
        try {
            return (ObjectNode) MAPPER.readTree(FIXTURES.resolve(name + ".json").toFile());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    List<String> asked(String path) {
        synchronized (requests) {
            return requests.stream().filter(request -> request.contains(" " + path)).toList();
        }
    }

    private void act(HttpExchange exchange) throws IOException {
        try (exchange) {
            JsonNode asked = MAPPER.readTree(exchange.getRequestBody());
            CompletableFuture<Void> end = ended.computeIfAbsent(
                    asked.path("holder").asText(), holder -> new CompletableFuture<>());
            if ("DELETE".equals(exchange.getRequestMethod())) {
                end.complete(null);
                requests.add("DELETE /v1/act " + asked);
                released.release();
                if (actIsSilent) {
                    closed.await();
                }
                send(exchange, 200, MAPPER.createObjectNode());
                return;
            }
            requests.add("POST /v1/act " + asked);
            during.accept(ClientWire.ACT);
            if (hangsUpOnAct) {
                return;
            }
            if (actIsSilent) {
                closed.await();
            }
            if (actsUntilStopped) {
                end.join();
            }
            int status = end.isDone() ? 409 : actFailure != null ? status(actFailure) : 200;
            actStatuses.add(status);
            send(exchange, status, end.isDone()
                    ? failure("cancelled", "The controls were taken back.")
                    : actFailure != null ? actFailure
                    : acted != null ? acted : doneAsAsked(asked));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int status(ObjectNode failure) {
        return ClientError.of(failure.path("error").asText()).map(ClientError::status).orElse(409);
    }

    static ObjectNode failure(String code, String message, String... done) {
        ObjectNode failure = MAPPER.createObjectNode().put("error", code)
                .put("message", message).put("ticks", done.length);
        ArrayNode results = failure.putArray("results");
        for (String type : done) {
            results.addObject().put("type", type);
        }
        return failure;
    }

    private ObjectNode doneAsAsked(JsonNode asked) {
        ObjectNode done = MAPPER.createObjectNode().put("ticks", asked.path("steps").size())
                .put("phase", hello.path("phase").asText())
                .put("visit", hello.path("visit").asLong())
                .put("synced", true).putNull("syncSkipped").putNull("screen");
        ArrayNode results = done.putArray("results");
        asked.path("steps").forEach(step ->
                results.addObject().put("type", step.path("type").asText()));
        done.putArray("shortcuts");
        return done;
    }

    private static void send(HttpExchange exchange, int status, ObjectNode body)
            throws IOException {
        byte[] bytes = MAPPER.writeValueAsBytes(body);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private void answer(HttpExchange exchange, ObjectNode body) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            String asked = new String(
                    exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI()
                    + " " + asked);
            during.accept(path);
            if (silent.contains(path)) {
                closed.await();
                return;
            }
            if (refusal != null && body != hello) {
                byte[] refused = MAPPER.writeValueAsBytes(MAPPER.createObjectNode()
                        .put("error", "internal").put("message", refusal));
                exchange.sendResponseHeaders(500, refused.length);
                exchange.getResponseBody().write(refused);
                return;
            }
            if (rejoinFailure != null && body == rejoined) {
                send(exchange, status(rejoinFailure), rejoinFailure);
                return;
            }
            ObjectNode sent = body.deepCopy();
            if (body != hello && body != rejoined) {
                sent.put("phase", hello.path("phase").asText());
                sent.put("visit", hello.path("visit").asLong() - visitsBehind);
            }
            if (body == screenshot && !asked.contains("\"slots\"")) {
                sent.putNull("slots");
            }
            byte[] bytes = MAPPER.writeValueAsBytes(sent);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void close() {
        closed.countDown();
        ended.values().forEach(end -> end.complete(null));
        server.stop(0);
        threads.shutdownNow();
    }
}
