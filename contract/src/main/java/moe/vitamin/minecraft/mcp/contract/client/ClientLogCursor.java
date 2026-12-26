package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record ClientLogCursor(String instanceId, long next) {

    private static final Pattern FORMAT = Pattern.compile("client-([0-9a-fA-F-]{1,64}):([0-9]{1,18})");

    public ClientLogCursor {
        Objects.requireNonNull(instanceId, "instanceId");
        if (next < 0) {
            throw new IllegalArgumentException("next must not be negative but was: " + next);
        }
    }

    public static ClientLogCursor parse(String text) {
        Matcher matcher = FORMAT.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "A client log cursor looks like client-<instanceId>:<number>. Use nextCursor from an earlier answer.");
        }
        return new ClientLogCursor(matcher.group(1), Long.parseLong(matcher.group(2)));
    }

    @Override
    public String toString() {
        return "client-" + instanceId + ":" + next;
    }
}
