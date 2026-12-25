package moe.vitamin.minecraft.mcp.client.control;

import com.sun.net.httpserver.Headers;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Set;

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
            throw new Refusal(403, "origin_not_allowed", "requests from a web page are not accepted");
        }
        String host = headers.getFirst("Host");
        if (host == null || !hosts.contains(host.toLowerCase(Locale.ROOT))) {
            throw new Refusal(403, "host_not_allowed", "the Host header must name this loopback port");
        }
        String authorization = headers.getFirst("Authorization");
        String offered = authorization != null && authorization.startsWith(SCHEME)
                ? authorization.substring(SCHEME.length())
                : "";
        if (!MessageDigest.isEqual(offered.getBytes(StandardCharsets.UTF_8), token)) {
            throw new Refusal(401, "unauthorized", "the bearer token is missing or wrong");
        }
    }
}
