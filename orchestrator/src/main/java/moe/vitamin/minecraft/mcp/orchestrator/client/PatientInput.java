package moe.vitamin.minecraft.mcp.orchestrator.client;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

final class PatientInput extends InputStream {

    private final Socket socket;
    private final InputStream in;
    private final long until;

    PatientInput(Socket socket, Duration inAll) throws IOException {
        this.socket = socket;
        this.in = socket.getInputStream();
        this.until = System.nanoTime() + inAll.toNanos();
    }

    @Override
    public int read() throws IOException {
        long left = TimeUnit.NANOSECONDS.toMillis(until - System.nanoTime());
        if (left <= 0) {
            throw new SocketTimeoutException("The other side took too long");
        }
        socket.setSoTimeout((int) left);
        return in.read();
    }
}
