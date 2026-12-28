package moe.vitamin.minecraft.mcp.contract.client;

import java.util.Base64;
import java.util.List;
import java.util.Objects;

public record Screenshot(
        String png,
        int width,
        int height,
        long frame,
        boolean synced,
        String syncSkipped,
        boolean settled,
        List<String> waitingFor,
        long framesDrawn,
        long waitedMillis,
        String phase,
        long visit,
        String screen,
        boolean focused,
        String renderer,
        List<SlotArea> slots,
        Integer guiScale) {

    public static final String SKIPPED_NOT_IN_PLAY = "not_in_play";
    public static final String SKIPPED_NO_REPLY = "no_reply";

    public static final String WAITING_SERVER = "server";
    public static final String WAITING_RESOURCE_RELOAD = "resource_reload";
    public static final String WAITING_TERRAIN = "terrain";
    public static final String WAITING_FRAMES = "frames";

    public Screenshot {
        Objects.requireNonNull(png, "png");
        Objects.requireNonNull(phase, "phase");
        waitingFor = waitingFor == null ? List.of() : List.copyOf(waitingFor);
        slots = slots == null ? null : List.copyOf(slots);
    }

    public byte[] image() {
        return Base64.getDecoder().decode(png);
    }
}
