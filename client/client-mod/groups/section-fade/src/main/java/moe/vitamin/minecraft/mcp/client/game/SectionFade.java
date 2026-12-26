package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.util.Util;

final class SectionFade {

    private SectionFade() {
    }

    static boolean over(LevelRenderer level) {
        long now = Util.getMillis();
        for (SectionRenderDispatcher.RenderSection section : level.getVisibleSections()) {
            if (section.getVisibility(now) < 1) {
                return false;
            }
        }
        return true;
    }
}
