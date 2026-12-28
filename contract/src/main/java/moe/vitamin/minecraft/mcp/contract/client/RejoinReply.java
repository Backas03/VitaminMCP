package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Objects;

public record RejoinReply(
        boolean joined,
        long waitedMillis,
        String phase,
        long visit,
        ClientHello.Server server,
        String screen,
        String reason) {

    public RejoinReply {
        Objects.requireNonNull(phase, "phase");
    }
}
