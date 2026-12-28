package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class StandInAgent implements AutoCloseable {

    static final String PLAYER = "Backas";
    static final String PLAYER_UUID = "c5ef3347-4593-3f39-8bb1-2eaa40dd986e";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    final List<String> calls = Collections.synchronizedList(new ArrayList<>());
    volatile Boolean readOnly = false;
    volatile Set<String> broken = Set.of();
    volatile String serverInfoFailure;
    final List<Line> log = Collections.synchronizedList(new ArrayList<>());
    volatile int linesPerPage = 200;
    final AtomicInteger drops = new AtomicInteger();
    volatile boolean online = true;
    volatile boolean saysOnline = true;
    volatile String version = "1.21.8 (MC: 1.21.8)";
    volatile JsonNode uptimeMillis;
    volatile boolean ticks = true;
    volatile boolean matches = true;
    volatile long stateQueryMillis;
    volatile boolean stallsInTheBody;
    volatile Consumer<String> during = tool -> { };

    record Line(String logger, String message) {
    }

    private final CountDownLatch closed = new CountDownLatch(1);
    private final HttpServer server;
    private final ExecutorService threads = Executors.newCachedThreadPool(task -> {
        Thread thread = new Thread(task, "stand-in-agent");
        thread.setDaemon(true);
        return thread;
    });

    StandInAgent() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.setExecutor(threads);
        server.createContext("/mcp", exchange -> {
            JsonNode request = MAPPER.readTree(exchange.getRequestBody());
            ObjectNode response = MAPPER.createObjectNode();
            response.put("jsonrpc", "2.0").put("id", 1);
            ObjectNode result = response.putObject("result");
            if ("tools/list".equals(request.path("method").asText())) {
                result.putArray("tools");
            } else {
                JsonNode params = request.path("params");
                String tool = params.path("name").asText();
                calls.add(tool + " " + params.path("arguments"));
                during.accept(tool);
                if ("server_info".equals(tool) && drops.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                    exchange.close();
                    return;
                }
                if (broken.contains(tool)) {
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                    return;
                }
                result.putArray("content").addObject().put("type", "text")
                        .put("text", answer(tool, params.path("arguments")).toString());
                result.put("isError", false);
                if (serverInfoFailure != null && "server_info".equals(tool)) {
                    ((ObjectNode) result.path("content").path(0)).put("text", serverInfoFailure);
                    result.put("isError", true);
                }
            }
            byte[] body = response.toString().getBytes(StandardCharsets.UTF_8);
            try (exchange) {
                exchange.sendResponseHeaders(200, body.length);
                if (stallsInTheBody) {
                    exchange.getResponseBody().flush();
                    closed.await();
                }
                exchange.getResponseBody().write(body);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    boolean asked(String prefix) {
        synchronized (calls) {
            return calls.stream().anyMatch(call -> call.startsWith(prefix));
        }
    }

    private JsonNode answer(String tool, JsonNode arguments) {
        ObjectNode payload = MAPPER.createObjectNode();
        switch (tool) {
            case "server_info" -> {
                payload.put("readOnly", readOnly)
                        .put("version", version)
                        .put("latestEventCursor", "events:41")
                        .put("latestLogCursor", "logs:7");
                if (uptimeMillis != null) {
                    payload.set("uptimeMillis", uptimeMillis);
                }
            }
            case "state_query" -> stateQuery(payload, arguments);
            case "wait_for" -> {
                boolean matched = "ticks".equals(arguments.path("condition").asText())
                        ? ticks : matches;
                payload.put("matched", matched).put("ticksObserved", 2)
                        .put("condition", arguments.path("condition").asText());
                payload.putArray("recentEvents");
                payload.putArray("recentLogs").add("nothing of note");
            }
            case "command_exec" -> payload.put("dispatched", true).putArray("output").add("Done");
            case "events_query" -> payload.putArray("items").addObject()
                    .put("type", "PlayerJoinEvent");
            case "logs_query" -> logsQuery(payload, arguments);
            default -> {
            }
        }
        return payload;
    }

    void logged(String logger, String message) {
        log.add(new Line(logger, message));
    }

    private void logsQuery(ObjectNode payload, JsonNode arguments) {
        ArrayNode items = payload.putArray("items");
        if (log.isEmpty()) {
            items.addObject().put("message", "hello");
            return;
        }
        search(List.copyOf(log), linesPerPage, arguments, payload);
    }

    static void search(List<Line> log, int most, JsonNode arguments, ObjectNode payload) {
        ArrayNode items = payload.putArray("items");
        Pattern pattern = Pattern.compile(arguments.path("pattern").asText(""));
        int limit = Math.min(most, arguments.path("limit").asInt(most));
        int at = arguments.path("cursor").asInt(0);
        for (; at < log.size() && items.size() < limit; at++) {
            Line line = log.get(at);
            if (pattern.matcher(line.message()).find()) {
                items.addObject().put("logger", line.logger()).put("message", line.message());
            }
        }
        payload.put("nextCursor", at < log.size() ? String.valueOf(at) : null);
    }

    private void stateQuery(ObjectNode payload, JsonNode arguments) {
        switch (arguments.path("kind").asText()) {
            case "player" -> {
                try {
                    Thread.sleep(stateQueryMillis);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                boolean here = online && PLAYER.equals(arguments.path("target").asText());
                payload.put("name", arguments.path("target").asText())
                        .put("uuid", here ? PLAYER_UUID : null)
                        .put("online", saysOnline ? here : null);
            }
            case "block" -> payload.put("block", "STONE");
            default -> {
                payload.put("view", "CHEST").put("title", "Shop").put("size", 54);
                payload.putArray("items").addObject().put("slot", 13)
                        .put("material", "DIAMOND").put("amount", 1).put("displayName", "Buy");
            }
        }
    }

    @Override
    public void close() {
        closed.countDown();
        server.stop(0);
        threads.shutdownNow();
    }
}
