package moe.vitamin.minecraft.mcp.smoke;

import java.net.InetAddress;
import java.net.UnknownHostException;

final class Guard {

    static final int FORBIDDEN_PORT = 25585;

    private Guard() {
    }

    static int port(int port) {
        if (port == FORBIDDEN_PORT) {
            throw new IllegalArgumentException("port " + FORBIDDEN_PORT
                    + " is never used: it can be a tunnel to a remote server");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port out of range: " + port);
        }
        return port;
    }

    static String loopbackAddress(String hostAndPort) {
        int colon = hostAndPort.lastIndexOf(':');
        if (colon < 0) {
            throw new IllegalArgumentException("expected host:port but was " + hostAndPort);
        }
        String host = hostAndPort.substring(0, colon);
        port(Integer.parseInt(hostAndPort.substring(colon + 1)));
        try {
            if (host.isEmpty() || !InetAddress.getByName(host).isLoopbackAddress()) {
                throw new IllegalArgumentException("only a loopback server is allowed: " + hostAndPort);
            }
        } catch (UnknownHostException e) {
            throw new IllegalArgumentException("unknown host: " + hostAndPort, e);
        }
        return hostAndPort;
    }
}
