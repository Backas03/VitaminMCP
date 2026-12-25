package moe.vitamin.minecraft.mcp.client.control;

public record GameState(
        boolean inWorld,
        String screen,
        boolean focused,
        boolean minimized,
        boolean reloading,
        long frame,
        String renderer) {

    public static final GameState STARTING = new GameState(false, null, false, false, true, 0, null);
}
