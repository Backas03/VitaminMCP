package moe.vitamin.minecraft.mcp.smoke;

import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;

final class FakeClient implements AutoCloseable {

    static final String TOKEN = "test-token";

    final String instanceId = UUID.randomUUID().toString();
    final List<String> inputs = new ArrayList<>();
    volatile int screenshots;
    volatile int quits;
    volatile String phase = "play";
    volatile boolean inWorld = true;
    volatile boolean terrainReady = true;
    volatile int framesPerState = 7;
    volatile int statesBehindAnInput;
    final java.util.concurrent.atomic.AtomicInteger unreadyStates = new java.util.concurrent.atomic.AtomicInteger();
    volatile boolean focused;
    volatile boolean minimized;
    volatile boolean allowed = true;
    volatile boolean synced = true;
    volatile boolean settled = true;
    volatile boolean leaksWhenNotAllowed;
    volatile boolean servesWhenNotAllowed;
    static final String PACK_PROMPT = "This server requires the use of a custom resource pack.";
    volatile String configurationScreen = PACK_PROMPT;
    volatile boolean serverless;
    volatile boolean harnessOpen;
    volatile long visit = 3;
    volatile long screenshotVisitAhead;
    volatile String screenTitle;
    volatile boolean ignoresToken;
    volatile boolean ignoresOrigin;
    volatile String typed = "localhost";
    volatile String refusal;
    volatile String openScreen;
    volatile String pointingAtBlock;
    volatile Integer hoveredSlot;
    volatile boolean reportsHoveredSlot = true;
    volatile List<String> features = List.of("screenshot");
    volatile Runnable onInput = () -> {
    };
    volatile Checks.Body onQuit = () -> {
    };
    volatile Runnable onHello = () -> {
    };
    volatile java.util.function.BiFunction<String, String, ClientControl.Response> onAct;
    volatile java.util.function.Supplier<Boolean> control;
    volatile java.util.function.Supplier<ClientControl.Response> inputRefusal = () -> null;
    private final HttpServer server;
    private long frame;
    private int statesBehind;
    private Map<String, Object> lastState;

    FakeClient(IntFunction<BufferedImage> screen) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            int status = 200;
            Object reply = Map.of();
            if (!ignoresToken
                    && !("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                status = 401;
                reply = error("unauthorized");
            } else if (!ignoresOrigin && exchange.getRequestHeaders().containsKey("Origin")) {
                status = 403;
                reply = error("origin_not_allowed");
            } else if (path.equals("/v1/hello")) {
                onHello.run();
                reply = hello();
            } else if (!allowed && !(path.equals("/v1/screenshot") && servesWhenNotAllowed)
                    && !(harnessOpen && path.startsWith("/harness/"))) {
                status = 403;
                reply = Fixtures.read("error-server-not-allowed");
            } else if (path.equals("/v1/act") && onAct != null) {
                ClientControl.Response acted = onAct.apply(exchange.getRequestMethod(), body);
                status = acted.status();
                reply = Json.parse(acted.body());
                delayStates();
            } else if (path.equals("/harness/state")) {
                reply = state();
            } else if (path.equals("/harness/input") && refusedInput() instanceof ClientControl.Response refused) {
                status = refused.status();
                reply = Json.parse(refused.body());
            } else if (path.equals("/harness/input")) {
                inputs.add(body);
                reply = input(body);
                onInput.run();
                delayStates();
            } else if (path.equals("/harness/quit")) {
                quits++;
                onQuit.run();
            } else if (path.equals("/v1/screenshot") && minimized) {
                status = 409;
                reply = error(refusal);
            } else if (path.equals("/v1/screenshot")) {
                reply = screenshot(screen.apply(++screenshots));
            } else {
                status = 404;
                reply = error("not_found");
            }
            byte[] bytes = Json.write(reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(run -> {
            Thread thread = new Thread(run);
            thread.setDaemon(true);
            return thread;
        }));
        server.start();
    }

    private ClientControl.Response refusedInput() {
        return inputRefusal.get();
    }

    private static Map<String, Object> error(String code) {
        return Map.of("error", code, "message", "refused: " + code);
    }

    private Map<String, Object> hello() {
        Map<String, Object> hello = Fixtures.read(allowed ? "hello-play" : "hello-not-allowed");
        hello.put("instanceId", instanceId);
        hello.put("phase", phase);
        hello.put("visit", visit);
        hello.put("features", features);
        if (control != null) {
            hello.put("control", control.get());
        }
        if (allowed) {
            Map<String, Object> where = new LinkedHashMap<>(Json.object(hello.get("server")));
            where.put("typed", typed);
            hello.put("server", where);
        } else if (leaksWhenNotAllowed) {
            hello.put("player", Map.of("name", "MarkerClient", "uuid", "x"));
        }
        if (serverless) {
            hello.put("server", null);
            hello.put("player", null);
        }
        return hello;
    }

    private synchronized void delayStates() {
        statesBehind = statesBehindAnInput;
    }

    private synchronized Map<String, Object> state() {
        if (statesBehind > 0 && lastState != null) {
            statesBehind--;
            return lastState;
        }
        frame += framesPerState;
        Map<String, Object> state = new HashMap<>(Map.of("inWorld", inWorld, "reloading", false,
                "frame", frame, "renderer", "fake renderer", "focused", focused, "minimized", minimized));
        state.put("pointingAtBlock", pointingAtBlock);
        if (reportsHoveredSlot) {
            state.put("hoveredSlot", hoveredSlot);
        }
        state.put("terrainReady", unreadyStates.getAndDecrement() <= 0 && terrainReady);
        state.put("screen", phase.equals("configuration") ? configurationScreen : screenTitle);
        lastState = state;
        return state;
    }

    private Map<String, Object> input(String body) {
        if (body.contains("key.mouse.left") && openScreen == null) {
            pointingAtBlock = null;
        }
        if (body.contains("key.keyboard.e\"")) {
            openScreen = openScreen == null ? "Crafting" : null;
        }
        Map<String, Object> outcome = new HashMap<>(Map.of("ticks", 1));
        outcome.put("screen", openScreen);
        return outcome;
    }

    private Map<String, Object> screenshot(BufferedImage image) throws IOException {
        boolean disconnected = phase.equals("disconnected");
        Map<String, Object> reply = Fixtures.read(disconnected ? "screenshot-disconnected" : "screenshot-settled");
        reply.put("png", Base64.getEncoder().encodeToString(Screens.png(image)));
        reply.put("visit", visit + screenshotVisitAhead);
        reply.put("width", image.getWidth());
        reply.put("height", image.getHeight());
        reply.put("focused", focused);
        if (!disconnected) {
            reply.put("synced", synced);
            reply.put("screen", openScreen);
        }
        reply.put("settled", settled);
        return reply;
    }

    int port() {
        return server.getAddress().getPort();
    }

    ClientControl control() {
        return new ClientControl(port(), TOKEN);
    }

    RunningClient running() {
        return new RunningClient(control(), instanceId, null);
    }

    void announce(Path home) throws IOException {
        Files.writeString(Files.createDirectories(home.resolve("clients")).resolve(instanceId + ".properties"),
                "instance-id=" + instanceId + "\nport=" + port() + "\ntoken=" + TOKEN + "\nwire=1\n");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
