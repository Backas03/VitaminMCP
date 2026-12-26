package moe.vitamin.minecraft.mcp.client.game;

import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

final class SectionWork {

    private SectionWork() {
    }

    static boolean allCompiled(SectionRenderDispatcher sections) {
        return sections.getToBatchCount() == 0;
    }

    static boolean allUploaded(SectionRenderDispatcher sections) {
        return sections.getToUpload() == 0;
    }
}
