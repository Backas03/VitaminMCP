package moe.vitamin.minecraft.mcp.client.control;

public record GameState(
        boolean inWorld,
        String screen,
        boolean focused,
        boolean minimized,
        boolean reloading,
        boolean terrainReady,
        String pointingAtBlock,
        long frame,
        String renderer) {

    public static final GameState STARTING = new GameState(false, null, false, false, true, false, null, 0, null);
}
