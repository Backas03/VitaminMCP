package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import moe.vitamin.minecraft.mcp.client.record.Recorder;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;
import moe.vitamin.minecraft.mcp.contract.client.ClientState;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ControlServer {

    static final int MOST_REQUESTS = 16;

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final byte[] LOOPBACK = {127, 0, 0, 1};
    private static final int MILLIS_PER_TICK = 50;
    private static final int NO_BODY = -1;
    private static final String QUIT = "POST /harness/quit";
    private static final String ACT = "POST " + ClientWire.ACT;
    private static final String HELLO = "GET " + ClientWire.HELLO;
    private static final String RELEASE = "DELETE " + ClientWire.ACT;
    private static final String RECORD = "POST " + ClientWire.RECORD;
    private static final String STOP_RECORDING = "DELETE " + ClientWire.RECORD;
    private static final String FRAMES = "GET " + ClientWire.RECORD_FRAMES;
    private static final Gson EVERY_FIELD = new GsonBuilder().serializeNulls().create();
    static final Gson JSON = new GsonBuilder().serializeNulls().disableHtmlEscaping()
            .registerTypeAdapter(ClientState.class, (JsonSerializer<ClientState>) ControlServer::windowOnlyWhenKnown)
            .create();

    private final String token;
    private final boolean harness;
    private final GameControl game;
    private final Duration limit;
    private final AtomicInteger threads = new AtomicInteger();

    private HttpServer server;
    private Reception reception;
    private ExecutorService requests;
    private RequestGuard guard;

    public ControlServer(String token, boolean harness, GameControl game, Duration limit) {
        this.token = token;
        this.harness = harness;
        this.game = game;
        this.limit = limit;
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), 0), 0);
        guard = new RequestGuard(token, port());
        requests = new ThreadPoolExecutor(
                0, MOST_REQUESTS, 1, TimeUnit.MINUTES, new SynchronousQueue<>(), this::thread);
        reception = new Reception(MOST_REQUESTS, this::thread);
        server.setExecutor(reception);
        server.createContext("/", this::handle);
        server.start();
        LOGGER.info("Control server listening on 127.0.0.1:{}", port());
        if (harness) {
            LOGGER.warn("The test harness is open. Any program that can read this client's handshake file can press "
                    + "its keys and close it, on any server.");
        }
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
        reception.close();
        requests.shutdownNow();
    }

    private Thread thread(Runnable task) {
        Thread thread = new Thread(task, "VitaminMCP-client-" + threads.incrementAndGet());
        thread.setDaemon(true);
        return thread;
    }

    private void handle(HttpExchange exchange) throws IOException {
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        try {
            guard.check(exchange.getRequestHeaders());
        } catch (Refusal refusal) {
            refuse(route, exchange, refusal);
            return;
        }
        if (!reception.letIn()) {
            exchange.close();
            return;
        }
        if (route.equals(HELLO) || route.equals(RELEASE)) {
            serve(route, exchange);
            return;
        }
        try {
            requests.execute(() -> serveLong(route, exchange));
        } catch (RejectedExecutionException full) {
            refuse(route, exchange, new Refusal(ClientError.BUSY, "This client is already working on " + MOST_REQUESTS
                    + " requests. Try again when one of them is done."));
        }
    }

    private void serveLong(String route, HttpExchange exchange) {
        try {
            serve(route, exchange);
        } catch (IOException gone) {
            LOGGER.debug("{} could not be answered", route, gone);
        }
    }

    private static void refuse(String route, HttpExchange exchange, Refusal refusal) throws IOException {
        try (exchange) {
            reply(exchange, refusal.status(), error(route, refusal));
        }
    }

    private void serve(String route, HttpExchange exchange) throws IOException {
        try (exchange) {
            try {
                game.authenticated();
                Object answer = harness && route.startsWith("/harness/", route.indexOf('/'))
                        ? harness(route, exchange)
                        : answer(route, exchange);
                if (answer instanceof Recorder.Reel reel) {
                    send(exchange, reel);
                    return;
                }
                reply(exchange, 200, encoded(answer));
            } catch (Refusal refusal) {
                reply(exchange, refusal.status(), error(route, refusal));
                return;
            } catch (RuntimeException failure) {
                LOGGER.error("{} failed", route, failure);
                reply(exchange, ClientError.INTERNAL.status(), error(route, new Refusal(ClientError.INTERNAL,
                        "The mod failed: " + game.inOneLine(failure.toString()) + ". The game log has the details.")));
                return;
            }
            if (harness && route.equals(QUIT)) {
                game.quit();
            }
        }
    }

    private Object answer(String route, HttpExchange exchange) throws IOException {
        return switch (route) {
            case HELLO -> game.hello();
            case "POST " + ClientWire.SCREENSHOT -> game.screenshot(ScreenshotBody.parse(body(exchange)));
            case "GET " + ClientWire.STATE -> {
                QueryParameters.none(exchange.getRequestURI().getRawQuery());
                yield game.look();
            }
            case "GET " + ClientWire.DIAGNOSTICS ->
                    game.diagnose(QueryParameters.diagnostics(exchange.getRequestURI().getRawQuery()));
            case "POST " + ClientWire.WAIT -> game.await(WaitBody.parse(body(exchange)));
            case ACT -> game.act(ActBody.request(body(exchange)));
            case RELEASE -> {
                game.release(ActBody.release(body(exchange)));
                yield new JsonObject();
            }
            case "POST " + ClientWire.REJOIN -> game.rejoin(RejoinBody.parse(body(exchange)));
            case RECORD -> game.record(RecordBody.parse(body(exchange)));
            case STOP_RECORDING -> game.stopRecording(
                    QueryParameters.recording(exchange.getRequestURI().getRawQuery(), false));
            case FRAMES -> game.recorded(QueryParameters.recording(exchange.getRequestURI().getRawQuery(), true));
            default -> throw new Refusal(ClientError.NOT_FOUND, "There is no " + route + ". This mod answers GET "
                    + ClientWire.HELLO + ", POST " + ClientWire.SCREENSHOT + ", GET " + ClientWire.STATE + ", GET "
                    + ClientWire.DIAGNOSTICS + ", POST " + ClientWire.WAIT + ", " + ACT + ", " + RELEASE + ", POST "
                    + ClientWire.REJOIN + ", " + RECORD + ", " + STOP_RECORDING + " and " + FRAMES + ".");
        };
    }

    private Object harness(String route, HttpExchange exchange) throws IOException {
        return switch (route) {
            case "GET /harness/state" -> game.state();
            case "POST /harness/input" -> input(body(exchange));
            case "GET /harness/window" -> await(game.window(), limit, () -> "the game showed no frame");
            case QUIT -> new JsonObject();
            default -> throw new Refusal(ClientError.NOT_FOUND, "There is no " + route + ".");
        };
    }

    private Object input(String body) {
        InputScript script = InputScript.parse(body);
        Duration allowed = limit.plusMillis((long) script.ticks() * MILLIS_PER_TICK);
        long before = game.state().frame();
        return await(game.input(script), allowed, () -> "the input did not finish" + progress(before));
    }

    private String progress(long before) {
        GameState state = game.state();
        String doing = state.reloading() ? "resources are still reloading"
                : state.terrainReady() ? "the terrain is ready"
                : "the terrain is still being drawn";
        return "; the game drew " + (state.frame() - before) + " frames and " + doing;
    }

    private static <T> T await(CompletableFuture<T> result, Duration limit, Supplier<String> progress) {
        try {
            return result.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) {
            result.cancel(false);
            throw new Refusal(ClientError.TIMEOUT, "after " + limit.toMillis() + " ms " + progress.get());
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Refusal refusal) {
                throw refusal;
            }
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            result.cancel(false);
            throw new Refusal(ClientError.TIMEOUT, "the client is shutting down");
        }
    }

    private static String body(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(ClientWire.MAX_REQUEST_BYTES + 1);
            if (bytes.length > ClientWire.MAX_REQUEST_BYTES) {
                throw new Refusal(ClientError.TOO_LARGE,
                        "The body may have at most " + ClientWire.MAX_REQUEST_BYTES + " bytes.");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static JsonElement windowOnlyWhenKnown(ClientState state, Type type, JsonSerializationContext context) {
        JsonObject json = EVERY_FIELD.toJsonTree(state).getAsJsonObject();
        if (state.window() == null) {
            json.remove("window");
        }
        return json;
    }

    private static byte[] encoded(Object answer) {
        byte[] json = JSON.toJson(answer).getBytes(StandardCharsets.UTF_8);
        if (json.length > ClientWire.MAX_RESPONSE_BYTES) {
            throw new Refusal(ClientError.IMAGE_TOO_LARGE, "The picture takes " + json.length + " bytes and at most "
                    + ClientWire.MAX_RESPONSE_BYTES + " can be sent. Make the game window smaller, or ask for a "
                    + "smaller width and height, and try again.");
        }
        return json;
    }

    private static byte[] error(String route, Refusal refusal) {
        if (route.equals(ACT)) {
            return JSON.toJson(refusal.progress()).getBytes(StandardCharsets.UTF_8);
        }
        JsonObject json = new JsonObject();
        json.addProperty("error", refusal.code());
        json.addProperty("message", refusal.getMessage());
        return JSON.toJson(json).getBytes(StandardCharsets.UTF_8);
    }

    private static void send(HttpExchange exchange, Recorder.Reel reel) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/octet-stream");
        long bytes = reel.bytes();
        exchange.sendResponseHeaders(200, bytes == 0 ? NO_BODY : bytes);
        if (bytes > 0) {
            reel.writeTo(exchange.getResponseBody());
            exchange.getResponseBody().flush();
        }
    }

    private static void reply(HttpExchange exchange, int status, byte[] json) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, json.length);
        exchange.getResponseBody().write(json);
        exchange.getResponseBody().flush();
    }
}
