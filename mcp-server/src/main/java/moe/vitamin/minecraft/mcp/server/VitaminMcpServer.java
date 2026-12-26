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
import java.util.Base64;
import java.util.Set;
import java.util.function.BiFunction;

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
    private final SetupPrompts prompts = new SetupPrompts(VERSION);
    private final BiFunction<String, JsonNode, ToolResult> invoker;

    private final boolean clientTools;

    VitaminMcpServer() {
        this(true);
    }

    VitaminMcpServer(boolean clientTools) {
        this.clientTools = clientTools;
        this.tools = new SessionTools(clientTools);
        this.invoker = tools::invoke;
    }

    VitaminMcpServer(BiFunction<String, JsonNode, ToolResult> invoker) {
        this.clientTools = true;
        this.tools = new SessionTools();
        this.invoker = invoker;
    }

    static VitaminMcpServer shared(String clientToolsSetting) {
        return new VitaminMcpServer(sharedClientTools(clientToolsSetting));
    }

    private static boolean sharedClientTools(String setting) {
        return "true".equals(setting);
    }

    public static void main(String[] args) throws IOException {
        ShotImage.headless();
        if (args.length == 0) {
            new ShotStore().cleanUpInBackground();
            new VitaminMcpServer().run(System.in, System.out);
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

        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                ObjectNode response = handle(line);
                if (response != null) {
                    out.println(response);
                }
            }
        } finally {
            close();
        }
    }

    ObjectNode handle(String line) {
        JsonNode request;
        try {
            request = MAPPER.readTree(line);
        } catch (IOException e) {
            return error(null, -32700, "Malformed JSON");
        }

        return handle(request);
    }

    synchronized ObjectNode handle(JsonNode request) {
        JsonNode id = request.has("id") ? request.get("id") : null;
        String method = request.path("method").asText("");
        JsonNode params = request.has("params") ? request.get("params") : MAPPER.createObjectNode();

        if (id == null || id.isNull()) {
            return null;
        }

        try {
            return switch (method) {
                case "initialize" -> success(id, initialize(params));
                case "ping" -> success(id, MAPPER.createObjectNode());
                case "tools/list" -> {
                    ObjectNode result = MAPPER.createObjectNode();
                    result.set("tools", tools.listTools());
                    yield success(id, result);
                }
                case "tools/call" -> success(id, callTool(params));
                case "prompts/list" -> {
                    ObjectNode result = MAPPER.createObjectNode();
                    result.set("prompts", prompts.list());
                    yield success(id, result);
                }
                case "prompts/get" -> success(id, prompts.get(params));
                default -> error(id, -32601, "Unknown method: " + method);
            };
        } catch (RuntimeException e) {

            System.err.println("Error handling " + method + ": " + e);
            return error(id, -32603, String.valueOf(e.getMessage()));
        }
    }

    void close() {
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
                                        + "renders wrong, use client_inspect; scenarios can wait "
                                        + "for that client and capture it too."
                                : ""));
        return result;
    }

    static String negotiateProtocolVersion(String requested) {
        return SUPPORTED_PROTOCOL_VERSIONS.contains(requested) ? requested : PROTOCOL_VERSION;
    }

    /** Runs a tool. */
    private ObjectNode callTool(JsonNode params) {
        String name = params.path("name").asText("");
        ObjectNode result = MAPPER.createObjectNode();

        try {
            ToolResult produced = invoker.apply(name, params.get("arguments"));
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
