package moe.vitamin.minecraft.mcp.smoke;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

final class PackHost implements AutoCloseable {

    private final HttpServer server;

    PackHost(Path pack) throws IOException {
        byte[] bytes = Files.readAllBytes(pack);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        server.createContext("/pack.zip", exchange -> {
            try (exchange) {
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/pack.zip";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
