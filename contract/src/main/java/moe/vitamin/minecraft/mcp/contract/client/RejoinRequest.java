package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record RejoinRequest(
        String holder,
        int holdMillis,
        long visit,
        String address,
        long serverUptimeMillis,
        int timeoutMillis) {

    public static final int DEFAULT_TIMEOUT_MILLIS = 20_000;
    public static final int MAX_TIMEOUT_MILLIS = 60_000;

    private static final int MAX_PORT = 65_535;
    private static final Pattern ADDRESS =
            Pattern.compile("(?:\\[[0-9A-Fa-f:.]+(?:%[\\w.-]+)?]|[\\w.-]{1,253}):(\\d{1,5})");

    public RejoinRequest {
        ActRequest.requireHolder(holder);
        ActRequest.requireHoldMillis(holdMillis);
        requireAddress(address);
        if (serverUptimeMillis < 0) {
            throw new IllegalArgumentException(
                    "serverUptimeMillis must not be negative but was: " + serverUptimeMillis);
        }
        if (timeoutMillis < 1 || timeoutMillis > MAX_TIMEOUT_MILLIS) {
            throw new IllegalArgumentException(
                    "timeoutMillis must be from 1 to " + MAX_TIMEOUT_MILLIS + " but was: " + timeoutMillis);
        }
    }

    private static void requireAddress(String address) {
        Objects.requireNonNull(address, "address");
        Matcher parts = ADDRESS.matcher(address);
        int port = parts.matches() ? Integer.parseInt(parts.group(1)) : 0;
        if (port < 1 || port > MAX_PORT) {
            throw new IllegalArgumentException("address must be a host and its port, such as localhost:25565 or "
                    + "[::1]:25565, but was: " + address);
        }
    }
}
