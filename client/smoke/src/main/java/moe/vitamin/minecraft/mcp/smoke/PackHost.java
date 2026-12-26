package moe.vitamin.minecraft.mcp.smoke;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

final class PackHost implements AutoCloseable {

    private static final String ONLY = "/pack.zip";

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    PackHost(Path pack) throws IOException {
        this(Map.of(ONLY, Files.readAllBytes(pack)));
    }

    PackHost(Map<String, byte[]> packs) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        packs.forEach((path, bytes) -> server.createContext(path, exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestURI().toString());
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        }));
        server.start();
    }

    String url() {
        return url(ONLY);
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    List<String> requests() {
        return List.copyOf(requests);
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
