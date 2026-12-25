package moe.vitamin.minecraft.mcp.smoke;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.awt.image.BufferedImage;

final class FakeClient implements AutoCloseable {

    static final String TOKEN = "test-token";

    final List<String> captures = new ArrayList<>();
    private final HttpServer server;
    boolean inWorld = true;
    private long frame;

    FakeClient(Path out, Function<String, BufferedImage> screen) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            int status = 200;
            Object reply = Map.of();
            if (!("Bearer " + TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                status = 401;
            } else if (exchange.getRequestURI().getPath().equals("/state")) {
                frame += 7;
                reply = Map.of("inWorld", inWorld, "reloading", false, "frame", frame, "renderer", "fake renderer");
            } else if (exchange.getRequestURI().getPath().equals("/capture")) {
                String name = exchange.getRequestURI().getQuery().substring("name=".length());
                captures.add(name);
                Path file = Files.createDirectories(out).resolve(name + ".png");
                Screens.save(screen.apply(name), file);
                reply = Map.of("file", file.toString(), "frame", ++frame, "width", 1280, "height", 720);
            }
            byte[] body = Json.write(reply).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    int port() {
        return server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
