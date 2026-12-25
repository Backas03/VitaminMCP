package moe.vitamin.minecraft.mcp.client.control;

import com.sun.net.httpserver.Headers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;
import moe.vitamin.minecraft.mcp.contract.client.ClientError;

final class RequestGuard {

    private static final String SCHEME = "Bearer ";

    private final byte[] token;
    private final Set<String> hosts;

    RequestGuard(String token, int port) {
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.hosts = Set.of("127.0.0.1:" + port, "localhost:" + port);
    }

    void check(Headers headers) {
        if (headers.containsKey("Origin")) {
            throw new Refusal(ClientError.ORIGIN_NOT_ALLOWED,
                    "Requests from a web page are not accepted. Send the request without an Origin header.");
        }
        String host = headers.getFirst("Host");
        if (host == null || !hosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw new Refusal(ClientError.HOST_NOT_ALLOWED,
                    "The Host header must be 127.0.0.1 or localhost with this port.");
        }
        String authorization = headers.getFirst("Authorization");
        String offered = authorization != null && authorization.startsWith(SCHEME)
                ? authorization.substring(SCHEME.length())
                : "";
        if (!MessageDigest.isEqual(offered.getBytes(StandardCharsets.UTF_8), token)) {
            throw new Refusal(ClientError.UNAUTHORIZED,
                    "The bearer token is missing or wrong. Read it from this client's handshake file.");
        }
    }
}
