package moe.vitamin.minecraft.mcp.client.capture;

import java.util.Base64;
import java.util.List;
import java.util.regex.Pattern;
import moe.vitamin.minecraft.mcp.client.control.GameState;
import moe.vitamin.minecraft.mcp.contract.client.ClientPhase;
import moe.vitamin.minecraft.mcp.contract.client.Screenshot;

public record Capture(
        GameState state,
        ClientPhase phase,
        long visit,
        boolean synced,
        String syncSkipped,
        boolean settled,
        List<String> waitingFor,
        long framesDrawn,
        long waitedMillis) {

    private static final int LONGEST_SCREEN = 200;
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]");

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
                visit,
                readable(state.screen()),
                state.focused(),
                state.renderer(),
                null);
    }

    private static String readable(String title) {
        if (title == null) {
            return null;
        }
        String visible = INVISIBLE.matcher(title).replaceAll("");
        return visible.codePointCount(0, visible.length()) <= LONGEST_SCREEN
                ? visible
                : visible.substring(0, visible.offsetByCodePoints(0, LONGEST_SCREEN));
    }
}
