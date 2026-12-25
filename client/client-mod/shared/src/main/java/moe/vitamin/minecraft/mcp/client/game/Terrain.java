package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.mixin.LightQueueAccessor;
import net.minecraft.client.Minecraft;

public final class Terrain {

    private int mostFreeBuffers;

    public boolean ready() {
        Minecraft minecraft = Minecraft.getInstance();
        int freeBuffers = minecraft.renderBuffers().sectionBufferPool().getFreeBufferCount();
        mostFreeBuffers = Math.max(mostFreeBuffers, freeBuffers);
        return minecraft.level != null
                && minecraft.player != null
                && !GameWindow.loadingTerrain(minecraft.screen)
                && ((LightQueueAccessor) minecraft.level).vitaminmcp$lightUpdateQueue().isEmpty()
                && minecraft.levelRenderer.hasRenderedAllSections()
                && freeBuffers == mostFreeBuffers;
    }
}
