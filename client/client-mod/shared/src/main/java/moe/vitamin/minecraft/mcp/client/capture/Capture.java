package moe.vitamin.minecraft.mcp.client.capture;

import java.util.Base64;
import java.util.List;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;
import moe.vitamin.minecraft.mcp.contract.client.SlotArea;

public record Capture(
        GameState state,
        ClientPhase phase,
        long visit,
        boolean synced,
        String syncSkipped,
        boolean settled,
        List<String> waitingFor,
        long framesDrawn,
        long waitedMillis,
        List<SlotArea> slots) {

    public Screenshot screenshot(byte[] png, int width, int height, int guiScale) {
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
                visit,
                PlainText.line(state.screen()),
                state.focused(),
                state.renderer(),
                slots,
                guiScale);
    }
}
