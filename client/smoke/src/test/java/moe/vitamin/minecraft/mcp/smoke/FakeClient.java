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
    volatile double glowInControl = 0.85;
    volatile double glowAfterALook = 0.42;
    volatile int borderStaysFor = 3;
    volatile boolean borderIsInScreenshotsInControl;
    volatile boolean windowShowsTheOtherSize;
    volatile boolean ignoresTheSize;
    volatile boolean staysAtTheOtherSize;
    volatile boolean ignoresTheGuiScale;
    volatile boolean hidesTheOtherSize;
    volatile boolean everyBorderSideButTheLeft;
    volatile boolean brightensOnceLeftAlone;
    volatile int framesOfAPictureThatNeverSettles;
    volatile double darkerAfterEverySize;
    volatile RecordRunTest.FakeFilm film;
    volatile boolean recordsWhenNotAllowed;
    private final Object shownPictures = new Object();
    private int windowPictures;
    private int windowPicturesSinceUse = 1_000;
    private boolean controlled;
    private boolean acted;
    private boolean leftAlone;
    private int sizesDrawn;
    private static final int[] WINDOW = {1280, 720, 2};
    private int[] drawn = WINDOW;
    volatile Runnable onInput = () -> {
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
            byte[] frames = null;
            if (!ignoresToken
                    && !("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                status = 401;
                reply = error("unauthorized");
            } else if (!ignoresOrigin && exchange.getRequestHeaders().containsKey("Origin")) {
                status = 403;
                reply = error("origin_not_allowed");
            } else if (path.equals("/v1/hello")) {
                reply = hello();
            } else if (path.equals("/v1/record") && film != null && exchange.getRequestMethod().equals("DELETE")) {
                ClientControl.Response recorded = film.stop();
                status = recorded.status();
                reply = Json.parse(recorded.body());
            } else if (path.equals("/v1/record/frames") && film != null) {
                frames = film.bytes();
            } else if (!allowed && !(path.equals("/v1/screenshot") && servesWhenNotAllowed)
                    && !(path.equals("/v1/record") && recordsWhenNotAllowed)
                    && !(harnessOpen && path.startsWith("/harness/"))) {
                status = 403;
                reply = Fixtures.read("error-server-not-allowed");
            } else if (path.equals("/v1/act") && onAct != null) {
                ClientControl.Response acted = onAct.apply(exchange.getRequestMethod(), body);
                status = acted.status();
                reply = Json.parse(acted.body());
                delayStates();
            } else if (path.equals("/v1/record") && film != null) {
                ClientControl.Response recorded = film.start();
                status = recorded.status();
                reply = Json.parse(recorded.body());
            } else if (path.equals("/harness/state")) {
                reply = state();
            } else if (path.equals("/harness/input") && refusedInput() instanceof ClientControl.Response refused) {
                status = refused.status();
                reply = Json.parse(refused.body());
            } else if (path.equals("/harness/window")) {
                reply = window(screen.apply(screenshots));
            } else if (path.equals("/harness/input")) {
                inputs.add(body);
                if (film != null) {
                    film.seen(false);
                }
                if (body.contains("\"ticks\":" + WindowRun.ACTING_TICKS)) {
                    act();
                }
                reply = input(body);
                onInput.run();
                delayStates();
            } else if (path.equals("/harness/quit")) {
                quits++;
            } else if (path.equals("/v1/screenshot") && minimized) {
                status = 409;
                reply = error(refusal);
            } else if (path.equals("/v1/screenshot")) {
                reply = screenshot(sized(screen.apply(++screenshots), Json.object(Json.parse(body))),
                        Json.object(Json.parse(body)));
                if (film != null) {
                    film.seen(body.contains("width"));
                }
            } else {
                status = 404;
                reply = error("not_found");
            }
            byte[] bytes = frames != null ? frames : Json.write(reply).getBytes(StandardCharsets.UTF_8);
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
        frame += framesPerState + (film == null ? 0 : film.drawnSinceAsked());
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

    private BufferedImage sized(BufferedImage image, Map<String, Object> request) {
        boolean resized = request.containsKey("width") || request.containsKey("guiScale");
        BufferedImage result = image;
        if (request.get("width") instanceof Number width && request.get("height") instanceof Number height
                && !ignoresTheSize) {
            result = WindowRun.resampled(image, width.intValue(), height.intValue());
        }
        synchronized (shownPictures) {
            if (staysAtTheOtherSize && !resized) {
                result = WindowRun.resampled(image, drawn[0], drawn[1]);
            }
            if (resized) {
                int[] last = drawn;
                drawn = new int[] {result.getWidth(), result.getHeight(), usedGuiScale(result, request)};
                awaitWindowPicture();
                if (!staysAtTheOtherSize) {
                    drawn = WINDOW;
                } else if (!request.containsKey("width")) {
                    drawn = last;
                }
                sizesDrawn++;
            }
            windowPicturesSinceUse = 0;
        }
        return borderIsInScreenshotsInControl && !inputs.isEmpty() ? bordered(result, 0.42, WindowRun.ORANGE) : shaded(result);
    }

    private void act() {
        synchronized (shownPictures) {
            controlled = true;
            awaitWindowPicture();
            controlled = false;
            acted = true;
            windowPicturesSinceUse = 0;
        }
    }

    private void awaitWindowPicture() {
        int before = windowPictures;
        long deadline = System.nanoTime() + 1_000_000_000L;
        try {
            while (windowPictures == before && System.nanoTime() < deadline) {
                shownPictures.wait(20);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Map<String, Object> window(BufferedImage image) {
        BufferedImage shown = image;
        double glow;
        int[] size;
        synchronized (shownPictures) {
            size = hidesTheOtherSize ? WINDOW : drawn;
            glow = film != null && film.showsItRecords() ? glowAfterALook : controlled ? glowInControl : windowPicturesSinceUse++ < borderStaysFor ? glowAfterALook : 0;
            leftAlone |= glow == 0 && acted;
            windowPictures++;
            shownPictures.notifyAll();
        }
        if (windowShowsTheOtherSize && size[0] != image.getWidth()) {
            shown = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_ARGB);
            shown.createGraphics().drawImage(image, 0, 0, size[0], size[1], null);
        }
        shown = shaded(shown);
        boolean recorded = film != null && film.showsItRecords();
        BufferedImage bordered = glow == 0 ? shown
                : bordered(shown, glow, recorded ? WindowRun.RED : WindowRun.ORANGE);
        byte[] rgb = new byte[bordered.getWidth() * bordered.getHeight() * 3];
        int at = 0;
        for (int y = bordered.getHeight() - 1; y >= 0; y--) {
            for (int x = 0; x < bordered.getWidth(); x++) {
                int color = bordered.getRGB(x, y);
                rgb[at++] = (byte) (color >> 16);
                rgb[at++] = (byte) (color >> 8);
                rgb[at++] = (byte) color;
            }
        }
        return Map.of("width", bordered.getWidth(), "height", bordered.getHeight(),
                "drawnWidth", size[0], "drawnHeight", size[1], "drawnGuiScale", size[2],
                "rgbFromTheBottom", Base64.getEncoder().encodeToString(rgb));
    }

    private BufferedImage shaded(BufferedImage image) {
        double dark;
        synchronized (shownPictures) {
            dark = darkerAfterEverySize * sizesDrawn + (brightensOnceLeftAlone && !leftAlone ? 0.05 : 0);
        }
        if (dark == 0) {
            return image;
        }
        BufferedImage result = Screens.copy(image);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int inside = Math.min(Math.min(x, image.getWidth() - 1 - x), Math.min(y, image.getHeight() - 1 - y));
                double share = inside < 100 ? dark : 0;
                int before = image.getRGB(x, y);
                result.setRGB(x, y, 0xFF000000 | mixed(before >> 16, 0, share) << 16
                        | mixed(before >> 8, 0, share) << 8 | mixed(before, 0, share));
            }
        }
        return result;
    }

    private BufferedImage bordered(BufferedImage image, double glow, int[] colour) {
        BufferedImage result = Screens.copy(image);
        int reach = 43;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                int left = everyBorderSideButTheLeft ? Integer.MAX_VALUE : x;
                int inside = Math.min(Math.min(left, image.getWidth() - 1 - x),
                        Math.min(y, image.getHeight() - 1 - y));
                double share = inside >= reach ? 0 : glow * Math.pow(1 - (double) inside / reach, 2);
                if (share > 0) {
                    int before = image.getRGB(x, y);
                    result.setRGB(x, y, 0xFF000000 | mixed(before >> 16, colour[0], share) << 16
                            | mixed(before >> 8, colour[1], share) << 8 | mixed(before, colour[2], share));
                }
            }
        }
        return result;
    }

    private static int mixed(int before, int colour, double share) {
        return (int) Math.round((before & 255) * (1 - share) + colour * share);
    }

    private int usedGuiScale(BufferedImage image, Map<String, Object> request) {
        return guiScale(image.getWidth(), image.getHeight(), ignoresTheGuiScale ? null : request.get("guiScale"));
    }

    private static int guiScale(int width, int height, Object chosen) {
        int largest = 1;
        while (width / (largest + 1) >= 320 && height / (largest + 1) >= 240) {
            largest++;
        }
        int wanted = chosen instanceof Number number ? number.intValue() : 2;
        return wanted == 0 ? largest : Math.min(wanted, largest);
    }

    private Map<String, Object> screenshot(BufferedImage image, Map<String, Object> request) throws IOException {
        boolean disconnected = phase.equals("disconnected");
        Map<String, Object> reply = Fixtures.read(disconnected ? "screenshot-disconnected" : "screenshot-settled");
        reply.put("png", Base64.getEncoder().encodeToString(Screens.png(image)));
        reply.put("visit", visit + screenshotVisitAhead);
        reply.put("width", image.getWidth());
        reply.put("height", image.getHeight());
        reply.put("focused", focused);
        reply.put("guiScale", usedGuiScale(image, request));
        if (!disconnected) {
            reply.put("synced", synced);
            reply.put("screen", openScreen);
        }
        reply.put("settled", settled);
        if (framesOfAPictureThatNeverSettles > 0) {
            reply.put("settled", false);
            reply.put("waitingFor", List.of("frames"));
            reply.put("framesDrawn", framesOfAPictureThatNeverSettles);
            reply.put("waitedMillis", 8_000);
        }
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
