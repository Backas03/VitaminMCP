package moe.vitamin.minecraft.mcp.client.control;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.client.capture.Capture;
import moe.vitamin.minecraft.mcp.client.input.InputScript;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ControlServer {

    private static final Logger LOGGER = LoggerFactory.getLogger("vitaminmcp-client");
    private static final byte[] LOOPBACK = {127, 0, 0, 1};
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private static final int MILLIS_PER_TICK = 50;
    private static final Pattern CAPTURE_NAME = Pattern.compile("[A-Za-z0-9_-][A-Za-z0-9._-]{0,63}");
    private static final Gson JSON = new GsonBuilder().serializeNulls().disableHtmlEscaping().create();

    private final ControlSettings settings;
    private final GameControl game;
    private final Duration limit;
    private final AtomicInteger threads = new AtomicInteger();

    private HttpServer server;
    private ExecutorService requests;
    private RequestGuard guard;

    public ControlServer(ControlSettings settings, GameControl game, Duration limit) {
        this.settings = settings;
        this.game = game;
        this.limit = limit;
    }

    public void start() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByAddress(LOOPBACK), settings.port()), 0);
        guard = new RequestGuard(settings.token(), port());
        requests = Executors.newCachedThreadPool(task -> {
            Thread thread = new Thread(task, "VitaminMCP-client-" + threads.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        server.setExecutor(requests);
        server.createContext("/", this::handle);
        server.start();
        LOGGER.info("Control server listening on 127.0.0.1:{}", port());
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public void stop() {
        server.stop(0);
        requests.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            try {
                guard.check(exchange.getRequestHeaders());
                reply(exchange, 200, answer(route, exchange));
            } catch (Refusal refusal) {
                reply(exchange, refusal.status(), error(refusal.code(), refusal.getMessage()));
                return;
            } catch (RuntimeException failure) {
                LOGGER.error("{} failed", route, failure);
                reply(exchange, 500, error("internal", failure.toString()));
                return;
            }
            if (route.equals("POST /quit")) {
                game.quit();
            }
        }
    }

    private String answer(String route, HttpExchange exchange) throws IOException {
        return switch (route) {
            case "GET /state" -> JSON.toJson(game.state());
            case "POST /capture" -> capture(exchange.getRequestURI().getRawQuery());
            case "POST /input" -> input(body(exchange));
            case "POST /quit" -> "{}";
            default -> throw new Refusal(404, "not_found", "no such endpoint: " + route);
        };
    }

    private String capture(String query) {
        String name = parameter(query, "name");
        if (name == null || !CAPTURE_NAME.matcher(name).matches()) {
            throw Refusal.badRequest("name must match " + CAPTURE_NAME);
        }
        long before = game.state().frame();
        Capture capture = await(game.capture(settings.out().resolve(name + ".png")), limit,
                () -> "no settled frame" + progress(before));
        JsonObject json = new JsonObject();
        json.addProperty("file", capture.file().toString());
        json.addProperty("frame", capture.frame());
        json.addProperty("width", capture.width());
        json.addProperty("height", capture.height());
        return JSON.toJson(json);
    }

    private String input(String body) {
        InputScript script = InputScript.parse(body);
        Duration allowed = limit.plusMillis((long) script.ticks() * MILLIS_PER_TICK);
        long before = game.state().frame();
        return JSON.toJson(await(game.input(script), allowed, () -> "the input did not finish" + progress(before)));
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
            throw Refusal.conflict("timeout", "after " + limit.toMillis() + " ms " + progress.get());
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof Refusal refusal) {
                throw refusal;
            }
            throw new IllegalStateException(failure.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            result.cancel(false);
            throw Refusal.conflict("timeout", "the client is shutting down");
        }
    }

    private static String parameter(String query, String name) {
        if (query == null) {
            return null;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0 && pair.substring(0, equals).equals(name)) {
                return URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static String body(HttpExchange exchange) throws IOException {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] bytes = in.readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new Refusal(413, "too_large", "the body is larger than " + MAX_BODY_BYTES + " bytes");
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private static String error(String code, String message) {
        JsonObject json = new JsonObject();
        json.addProperty("error", code);
        json.addProperty("message", message);
        return JSON.toJson(json);
    }

    private static void reply(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.getResponseBody().flush();
    }
}
