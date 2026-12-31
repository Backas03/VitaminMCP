package moe.vitamin.minecraft.mcp.client.record;

import moe.vitamin.minecraft.mcp.contract.client.Recording;

public record FrameSize(int width, int height) {

    public static final int PIXEL_BYTES = 4;

    private static final int LEAST = 2;
    private static final double HARDLY_SEEN = 0.015;

    public static FrameSize of(int windowWidth, int windowHeight) {
        double scale = Math.min(1, Math.min(
                (double) Recording.MAX_WIDTH / windowWidth, (double) Recording.MAX_HEIGHT / windowHeight));
        return new FrameSize(even(windowWidth * scale), even(windowHeight * scale));
    }

    public FrameSize shown(int windowWidth, int windowHeight) {
        double wide = (double) width / windowWidth;
        double high = (double) height / windowHeight;
        if (Math.abs(wide / high - 1) < HARDLY_SEEN) {
            return this;
        }
        double scale = Math.min(wide, high);
        return new FrameSize(
                Math.clamp(Math.round(windowWidth * scale), 1, width),
                Math.clamp(Math.round(windowHeight * scale), 1, height));
    }

    public int bytes() {
        return width * height * PIXEL_BYTES;
    }

    private static int even(double length) {
        return Math.max(LEAST, (int) Math.round(length) / 2 * 2);
    }
}
