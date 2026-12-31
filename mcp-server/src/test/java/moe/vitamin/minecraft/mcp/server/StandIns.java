package moe.vitamin.minecraft.mcp.server;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import moe.vitamin.minecraft.mcp.contract.client.ClientWire;

final class StandIns {

    static final Duration PATIENCE = Duration.ofSeconds(1);
    static final int PROXY = 25565;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    final Map<String, Session> sessions = new LinkedHashMap<>();
    final AtomicLong skippedNanos = new AtomicLong();
    final Map<String, String> environment = new HashMap<>();
    final ClientTools tools;
    private final Path home;
    private final String realHome;
    private final List<AutoCloseable> open = new ArrayList<>();

    StandIns(Path home) {
        assumeTrue(System.getenv("VITAMINMCP_HOME") == null);
        this.home = home;
        realHome = System.getProperty("user.home");
        System.setProperty("user.home", home.toString());
        tools = new ClientTools(PATIENCE, () -> System.nanoTime() + skippedNanos.get(),
                StandInFfmpeg.with(environment::get));
        open.add(tools::close);
    }

    StandInMod mod(String id) throws IOException {
        StandInMod mod = new StandInMod(id);
        mod.hello.put("control", true);
        open.add(mod);
        return mod;
    }

    StandInAgent agent() throws IOException {
        StandInAgent agent = new StandInAgent();
        open.add(agent);
        return agent;
    }

    StandInAgent session(String name) throws IOException {
        return session(name, PROXY);
    }

    StandInAgent session(String name, int port) throws IOException {
        StandInAgent agent = agent();
        start(name, agent, port);
        return agent;
    }

    void start(String name, StandInAgent agent, int port) {
        Session session = new Session("127.0.0.1", port, agent.port(), "agent-token", false, null,
                home.resolve("no-runner"));
        open.add(session::close);
        sessions.put(name, session);
    }

    JsonNode act(String steps) {
        return act(steps, null, null);
    }

    JsonNode act(String steps, String client, String session) {
        return act(steps, client, session, new Call());
    }

    JsonNode act(String steps, String client, String session, Call call) {
        ObjectNode arguments = MAPPER.createObjectNode();
        arguments.set("steps", json(steps));
        if (client != null) {
            arguments.put("client", client);
        }
        if (session != null) {
            arguments.put("session", session);
        }
        return tools.act(arguments, sessions, call).payload();
    }

    String refusal(String steps) {
        return refusal(steps, null, null);
    }

    String refusal(String steps, String client, String session) {
        return assertThrows(RuntimeException.class, () -> act(steps, client, session))
                .getMessage();
    }

    JsonNode state() {
        return inspect("{'what':'state'}", new Call());
    }

    JsonNode inspect(String arguments, Call call) {
        return tools.inspect(json(arguments), sessions, call).payload();
    }

    static JsonNode json(String text) {
        try {
            return MAPPER.readTree(text.replace('\'', '"'));
        } catch (IOException e) {
            throw new IllegalArgumentException(text, e);
        }
    }

    static List<JsonNode> posted(StandInMod mod, String path) {
        String post = "POST " + path + " ";
        return mod.asked(path).stream().filter(asked -> asked.startsWith(post)).map(asked -> {
            try {
                return MAPPER.readTree(asked.substring(post.length()));
            } catch (IOException e) {
                throw new IllegalArgumentException(asked, e);
            }
        }).toList();
    }

    static List<JsonNode> acts(StandInMod mod) {
        return posted(mod, ClientWire.ACT);
    }

    static List<String> releases(StandInMod mod) {
        return mod.asked(ClientWire.ACT).stream()
                .filter(asked -> asked.startsWith("DELETE ")).toList();
    }

    void close() throws Exception {
        for (int i = open.size() - 1; i >= 0; i--) {
            open.get(i).close();
        }
        if (realHome != null) {
            System.setProperty("user.home", realHome);
        }
    }
}
