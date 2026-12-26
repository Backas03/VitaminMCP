package moe.vitamin.minecraft.mcp.contract.client;

import java.util.List;
import java.util.Objects;

public record WaitReply(
        boolean matched, long waitedMillis, List<String> waitingFor, String phase, long visit, String screen) {

    public static final String WAITING_PACK = "pack";
    public static final String WAITING_PACK_PROMPT = "pack_prompt";
    public static final String WAITING_PACK_DOWNLOAD = "pack_download";
    public static final String WAITING_SCREEN = "screen";

    public WaitReply {
        Objects.requireNonNull(phase, "phase");
        waitingFor = waitingFor == null ? List.of() : List.copyOf(waitingFor);
    }

    public static String packFailed(PackStatus status) {
        return "pack_" + status.wire();
    }
}
