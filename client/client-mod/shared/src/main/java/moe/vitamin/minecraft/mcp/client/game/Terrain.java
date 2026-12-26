package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.mixin.LightQueueAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

public final class Terrain {

    private int mostFreeBuffers;

    public boolean ready() {
        Minecraft minecraft = Minecraft.getInstance();
        SectionRenderDispatcher sections = minecraft.levelRenderer.getSectionRenderDispatcher();
        boolean compiled = sections != null && SectionWork.allCompiled(sections);
        boolean idle = everyBufferIsFree(
                sections != null, minecraft.renderBuffers().sectionBufferPool().getFreeBufferCount());
        return compiled
                && idle
                && SectionWork.allUploaded(sections)
                && SectionFade.over(minecraft.levelRenderer)
                && minecraft.level != null
                && minecraft.player != null
                && !GameWindow.loadingTerrain(minecraft.screen)
                && ((LightQueueAccessor) minecraft.level).vitaminmcp$lightUpdateQueue().isEmpty();
    }

    boolean everyBufferIsFree(boolean inWorld, int freeBuffers) {
        mostFreeBuffers = inWorld ? Math.max(mostFreeBuffers, freeBuffers) : freeBuffers;
        return freeBuffers == mostFreeBuffers;
    }
}
