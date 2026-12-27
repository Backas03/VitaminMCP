package moe.vitamin.minecraft.mcp.client.launch;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import moe.vitamin.minecraft.mcp.contract.client.LaunchTicket;
import moe.vitamin.minecraft.mcp.contract.client.LifelineLine;

final class Lifeline {

    static final Duration PATIENCE = Duration.ofSeconds(5);

    private final Socket socket;

    private Runnable join;

    private Lifeline(Socket socket) {
        this.socket = socket;
    }

    static Lifeline open(LaunchTicket ticket, LifelineLine.Game game, Duration patience) throws IOException {
        Socket socket = new Socket(Proxy.NO_PROXY);
        try {
            long until = System.nanoTime() + patience.toNanos();
            socket.connect(new InetSocketAddress(LaunchedGame.loopback(), ticket.lifelinePort()),
                    (int) patience.toMillis());
            socket.setTcpNoDelay(true);
            new LifelineLine.GameSecret(ticket.gameSecret()).write(socket.getOutputStream());
            if (!(LifelineLine.read(new Awaited(socket, until)) instanceof LifelineLine.ServerSecret answer)
                    || !ticket.isServerSecret(answer.secret())) {
                throw new IOException("what answers is not the VitaminMCP that asked for this game");
            }
            socket.setSoTimeout(0);
            game.write(socket.getOutputStream());
            switch (LifelineLine.read(socket.getInputStream())) {
                case LifelineLine.Start allowed -> {
                    return new Lifeline(socket);
                }
                case LifelineLine.Refused refused -> throw refusal(refused);
                default -> throw unexpected();
            }
        } catch (IOException | RuntimeException failure) {
            socket.close();
            throw failure;
        }
    }

    void watch() throws IOException {
        while (true) {
            switch (LifelineLine.read(socket.getInputStream())) {
                case LifelineLine.Join allowed -> joinOnce().run();
                case LifelineLine.Refused refused -> throw refusal(refused);
                default -> throw unexpected();
            }
        }
    }

    synchronized void askToJoin(Runnable whenAllowed) throws IOException {
        join = whenAllowed;
        new LifelineLine.Joining().write(socket.getOutputStream());
    }

    synchronized void announce(UUID instanceId) throws IOException {
        new LifelineLine.Instance(instanceId).write(socket.getOutputStream());
    }

    synchronized void giveUp() throws IOException {
        new LifelineLine.Refused("mod_failed").write(socket.getOutputStream());
    }

    private synchronized Runnable joinOnce() throws IOException {
        if (join == null) {
            throw unexpected();
        }
        Runnable allowed = join;
        join = null;
        return allowed;
    }

    private static IOException refusal(LifelineLine.Refused refused) {
        return new IOException("VitaminMCP refused it with " + refused.reason());
    }

    private static IOException unexpected() {
        return new IOException("VitaminMCP does not speak as expected; it and this mod may be of different versions");
    }

    private static final class Awaited extends InputStream {
        private final Socket socket;
        private final long until;

        private Awaited(Socket socket, long until) {
            this.socket = socket;
            this.until = until;
        }

        @Override
        public int read() throws IOException {
            long left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
            if (left <= 0) {
                throw late();
            }
            socket.setSoTimeout((int) left);
            try {
                return socket.getInputStream().read();
            } catch (SocketTimeoutException silent) {
                throw late();
            }
        }

        private static IOException late() {
            return new SocketTimeoutException("VitaminMCP took too long to answer");
        }
    }
}
