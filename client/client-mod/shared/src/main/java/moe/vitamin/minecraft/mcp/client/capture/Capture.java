package moe.vitamin.minecraft.mcp.client.capture;

import java.util.Base64;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;

public record Capture(
        GameState state,
        ClientPhase phase,
        boolean synced,
        String syncSkipped,
        boolean settled,
        List<String> waitingFor,
        long framesDrawn,
        long waitedMillis) {

    public Screenshot screenshot(byte[] png, int width, int height) {
        return new Screenshot(
                Base64.getEncoder().encodeToString(png),
                width,
                height,
                state.frame(),
                synced,
                syncSkipped,
                settled,
                waitingFor,
                framesDrawn,
                waitedMillis,
                phase.wire(),
                state.screen(),
                state.focused(),
                state.renderer());
    }
}
