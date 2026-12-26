package moe.vitamin.minecraft.mcp.server;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.Socket;

final class ExitsOnDemand {

    private ExitsOnDemand() {
    }

    public static void main(String[] args) throws IOException {
        Thread waiting = new Thread(() -> {
            try (Socket parent = new Socket(
                    InetAddress.getByName("127.0.0.1"), Integer.parseInt(args[0]))) {
                parent.getInputStream().read();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            System.exit(0);
        });
        waiting.setDaemon(true);
        waiting.start();
        VitaminMcpServer.main(new String[0]);
    }
}
