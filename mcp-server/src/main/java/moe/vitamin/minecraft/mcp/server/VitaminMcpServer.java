package moe.vitamin.minecraft.mcp.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** The MCP server a client such as Claude Code launches. */
public final class VitaminMcpServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String PROTOCOL_VERSION = "2025-06-18";
    private static final Set<String> SUPPORTED_PROTOCOL_VERSIONS =
            Set.of("2025-06-18", "2025-03-26", "2024-11-05");

    /** This build, from the jar manifest, or "dev" when running from classes rather than a jar. */
    private static final String VERSION = version();

    private static String version() {
        String declared = VitaminMcpServer.class.getPackage().getImplementationVersion();
        return declared == null ? "dev" : declared;
    }

    private final SessionTools tools;
    private final SetupPrompts prompts;
    private final Invoker invoker;
    private final Map<Call, Accepted> waiting = new ConcurrentHashMap<>();
    private final ReentrantLock turn = new ReentrantLock(true);

    private final boolean clientTools;

    private interface Invoker {
        ToolResult invoke(String name, JsonNode arguments, Call call);
    }

    record Accepted(JsonNode id, String method, JsonNode params, Call call) {

        private boolean endsWithTheInput() {
            return "tools/call".equals(method) && SessionTools.endsWithTheInput(
                    params.path("name").asText(""), params.get("arguments"));
        }
    }

    VitaminMcpServer() {
        this(true);
    }

    VitaminMcpServer(boolean clientTools) {
        this(clientTools, new SessionTools(clientTools));
    }

    VitaminMcpServer(boolean clientTools, Supplier<Path> configuredRunner) {
        this(clientTools, new SessionTools(clientTools, configuredRunner));
    }

    VitaminMcpServer(LaunchTools launches, Supplier<Path> configuredRunner) {
        this(true, new SessionTools(true, launches, configuredRunner));
    }

    private VitaminMcpServer(boolean clientTools, SessionTools tools) {
        this.clientTools = clientTools;
        this.prompts = new SetupPrompts(VERSION, clientTools);
        this.tools = tools;
        this.invoker = tools::invoke;
    }

    VitaminMcpServer(BiFunction<String, JsonNode, ToolResult> invoker) {
        this.clientTools = true;
        this.prompts = new SetupPrompts(VERSION, true);
        this.tools = new SessionTools();
        this.invoker = (name, arguments, call) -> invoker.apply(name, arguments);
    }

    static VitaminMcpServer stdio(UnaryOperator<String> environment) {
        return new VitaminMcpServer(
                LaunchTools.of(System.getProperty("os.name"), environment),
                SessionTools::runnerBesideThisJar);
    }

    static VitaminMcpServer shared(String clientToolsSetting) {
        return new VitaminMcpServer(sharedClientTools(clientToolsSetting));
    }

    static VitaminMcpServer shared(String clientToolsSetting, Supplier<Path> configuredRunner) {
        return new VitaminMcpServer(sharedClientTools(clientToolsSetting), configuredRunner);
    }

    private static boolean sharedClientTools(String setting) {
        return "true".equals(setting);
    }

    public static void main(String[] args) throws IOException {
        ShotImage.headless();
        if (args.length == 0) {
            new ShotStore().cleanUpInBackground();
            VitaminMcpServer server = stdio(System::getenv);
            Runtime.getRuntime().addShutdownHook(new Thread(
                    server::letGo, "VitaminMCP-stdio-shutdown"));
            server.run(System.in, System.out);
        } else
            runHttp(args);
    }

    private static void runHttp(String[] args) throws IOException {
        int port = parsePort(args);
        try (VitaminMcpHttpServer server = new VitaminMcpHttpServer(port)) {
            Runtime.getRuntime().addShutdownHook(new Thread(server::close, "VitaminMCP-http-shutdown"));
            server.start();
            if (sharedClientTools(System.getenv("VITAMINMCP_CLIENT_TOOLS"))) {
                new ShotStore().cleanUpInBackground();
            }
            server.await();
        }
    }

    private static int parsePort(String[] args) {
        if (args.length > 2 || !"--http".equals(args[0])) {
            throw new IllegalArgumentException("Usage: java -jar mcp-server.jar [--http [port]]");
        }
        if (args.length == 1) {
            return VitaminMcpHttpServer.DEFAULT_PORT;
        }
        try {
            int port = Integer.parseInt(args[1]);
            if (port < 0 || port > 65535) {
                throw new NumberFormatException();
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("HTTP port must be between 0 and 65535: " + args[1]);
        }
    }

    void run(InputStream input, OutputStream output) throws IOException {
        PrintStream out = new PrintStream(output, true, StandardCharsets.UTF_8);
        BufferedReader in = new BufferedReader(
                new InputStreamReader(input, StandardCharsets.UTF_8));

        System.err.println("VitaminMCP server ready on stdio");

        ExecutorService worker = Executors.newSingleThreadExecutor(
                task -> new Thread(task, "VitaminMCP-stdio-tools"));
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                Supplier<ObjectNode> answer = read(line);
                worker.execute(() -> {
                    ObjectNode response = answer.get();
                    if (response != null) {
                        out.writeBytes(written(response));
                        out.println();
                    }
                });
            }
        } finally {
            waiting.values().stream().filter(Accepted::endsWithTheInput)
                    .forEach(accepted -> accepted.call().cancel());
            tools.closeLaunch();
            worker.close();
            close();
        }
    }

    private Supplier<ObjectNode> read(String line) {
        JsonNode request;
        try {
            request = MAPPER.readTree(line);
        } catch (IOException e) {
            return () -> error(null, -32700, "Malformed JSON");
        }
        Accepted accepted = accept(request);
        return () -> accepted == null ? null : answer(accepted);
    }

    ObjectNode handle(String line) {
        return read(line).get();
    }

    ObjectNode handle(JsonNode request) {
        Accepted accepted = accept(request);
        return accepted == null ? null : answer(accepted);
    }

    private Accepted accept(JsonNode request) {
        JsonNode id = request.has("id") ? request.get("id") : null;
        String method = request.path("method").asText("");
        JsonNode params = request.has("params") ? request.get("params") : MAPPER.createObjectNode();

        if (id == null || id.isNull()) {
            if ("notifications/cancelled".equals(method)) {
                JsonNode cancelled = params.path("requestId");
                waiting.values().stream().filter(accepted -> accepted.id().equals(cancelled))
                        .forEach(accepted -> accepted.call().cancel());
            }
            return null;
        }
        Accepted accepted = new Accepted(id, method, params, new Call());
        waiting.put(accepted.call(), accepted);
        return accepted;
    }

    private ObjectNode answer(Accepted accepted) {
        turn.lock();
        try {
            if (accepted.call().cancelled()) {
                return null;
            }
            ObjectNode response = respond(accepted);
            return accepted.call().cancelled() ? null : response;
        } finally {
            waiting.remove(accepted.call());
            turn.unlock();
        }
    }

    private ObjectNode respond(Accepted accepted) {
        JsonNode id = accepted.id();
        String method = accepted.method();
        JsonNode params = accepted.params();
        try {
            return switch (method) {
                case "initialize" -> success(id, initialize(params));
                case "ping" -> success(id, MAPPER.createObjectNode());
                case "tools/list" -> {
                    ObjectNode result = MAPPER.createObjectNode();
                    result.set("tools", tools.listTools());
                    yield success(id, result);
                }
                case "tools/call" -> success(id, callTool(params, accepted.call()));
                case "prompts/list" -> {
                    ObjectNode result = MAPPER.createObjectNode();
                    result.set("prompts", prompts.list());
                    yield success(id, result);
                }
                case "prompts/get" -> success(id, prompts.get(params));
                default -> error(id, -32601, "Unknown method: " + method);
            };
        } catch (RuntimeException | Error e) {

            System.err.println("Error handling " + method + ": " + e);
            return error(id, -32603, String.valueOf(e.getMessage()));
        }
    }

    static byte[] written(ObjectNode response) {
        try {
            return response.toString().getBytes(StandardCharsets.UTF_8);
        } catch (RuntimeException | Error e) {
            System.err.println("Error writing an answer: " + e);
            return error(response.get("id"), -32603, String.valueOf(e.getMessage()))
                    .toString().getBytes(StandardCharsets.UTF_8);
        }
    }

    CompletableFuture<Void> stopControl() {
        waiting.keySet().forEach(Call::cancel);
        return tools.stopControl();
    }

    void letGo() {
        CompletableFuture<Void> released = stopControl();
        tools.closeLaunch();
        released.join();
    }

    void close() {
        letGo();
        tools.close();
    }

    private ObjectNode initialize(JsonNode params) {
        ObjectNode result = MAPPER.createObjectNode();
        result.put("protocolVersion", negotiateProtocolVersion(
                params.path("protocolVersion").asText(PROTOCOL_VERSION)));
        ObjectNode capabilities = result.putObject("capabilities");
        capabilities.putObject("tools");
        capabilities.putObject("prompts");

        ObjectNode info = result.putObject("serverInfo");
        info.put("name", "VitaminMCP");
        info.put("version", VERSION);

        result.put("instructions",
                "Drives a Minecraft server for plugin testing: real bots connect over the "
                        + "protocol while an agent inside the server reports what happened. "
                        + "Call session_start first with the agent's token. Then either spawn "
                        + "bots and act step by step, or hand bot_run_scenario a whole scenario "
                        + "— it reports which step failed and what the server was doing at that "
                        + "moment. Prefer wait_for over waiting yourself; there is no sleep. "
                        + "On this machine session_start needs no arguments — the agent leaves "
                        + "its host, ports and token where it reads them. If no agent answers, "
                        + "the server has not got the plugin yet: the 'setup' prompt installs "
                        + "it."
                        + (clientTools
                                ? " To see what a player's real client renders, or why it "
                                        + "renders wrong, have the user install the VitaminMCP "
                                        + "client mod and join the server ('setup' covers it), "
                                        + "call session_start, then client_inspect; scenarios "
                                        + "can wait for that client and capture it too. "
                                        + "client_act presses keys and clicks in it, once the "
                                        + "person at the game has switched that on: ask them, "
                                        + "never do it yourself."
                                : ""));
        return result;
    }

    static String negotiateProtocolVersion(String requested) {
        return SUPPORTED_PROTOCOL_VERSIONS.contains(requested) ? requested : PROTOCOL_VERSION;
    }

    /** Runs a tool. */
    private ObjectNode callTool(JsonNode params, Call call) {
        String name = params.path("name").asText("");
        ObjectNode result = MAPPER.createObjectNode();

        try {
            ToolResult produced = invoker.invoke(name, params.get("arguments"), call);
            ArrayNode content = result.putArray("content");
            content.addObject()
                    .put("type", "text")
                    .put("text", writeText(produced.payload()));
            for (ToolResult.Image image : produced.images()) {
                content.addObject()
                        .put("type", "image")
                        .put("data", Base64.getEncoder().encodeToString(image.data()))
                        .put("mimeType", image.mimeType());
            }
            result.put("isError", false);
        } catch (RuntimeException e) {
            result.putArray("content").addObject()
                    .put("type", "text")
                    .put("text", String.valueOf(e.getMessage()));
            result.put("isError", true);
        }
        return result;
    }

    /** Compact on purpose: the reader is a model, and pretty-printing only costs its context. */
    private static String writeText(JsonNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            return String.valueOf(node);
        }
    }

    private static ObjectNode success(JsonNode id, JsonNode result) {
        ObjectNode response = MAPPER.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id);
        response.set("result", result);
        return response;
    }

    private static ObjectNode error(JsonNode id, int code, String message) {
        ObjectNode response = MAPPER.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", id == null ? MAPPER.nullNode() : id);
        ObjectNode error = response.putObject("error");
        error.put("code", code);
        error.put("message", message);
        return response;
    }

}
