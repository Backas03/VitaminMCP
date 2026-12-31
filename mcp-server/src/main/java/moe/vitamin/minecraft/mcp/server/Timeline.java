package moe.vitamin.minecraft.mcp.server;

import moe.vitamin.minecraft.mcp.contract.client.RecordedFrame;
import moe.vitamin.minecraft.mcp.testkit.ClientLink;

final class Timeline {

    private final ClientLink.Frames frames;
    private final int perSecond;
    private final int ticks;
    private RecordedFrame shown;
    private RecordedFrame coming;
    private int tick;

    Timeline(ClientLink.Frames frames, int perSecond, long millis) {
        this.frames = frames;
        this.perSecond = perSecond;
        this.ticks = (int) Math.max(1, Math.ceilDiv(millis * perSecond, 1_000L));
        this.shown = frames.next();
        this.coming = frames.next();
    }

    byte[] next() {
        if (tick == ticks) {
            while (coming != null) {
                coming = frames.next();
            }
            return null;
        }
        while (coming != null && (long) coming.millis() * perSecond <= tick * 1_000L) {
            shown = coming;
            coming = frames.next();
        }
        tick++;
        return shown.jpeg();
    }
}
