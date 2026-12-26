package moe.vitamin.minecraft.mcp.client.game;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import moe.vitamin.minecraft.mcp.client.mixin.LayerBuffersAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.SectionBuffersAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.StagedUploadsAccessor;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

final class SectionWork {

    private SectionWork() {
    }

    static boolean allCompiled(SectionRenderDispatcher sections) {
        return sections.isQueueEmpty();
    }

    static boolean allUploaded(SectionRenderDispatcher sections) {
        sections.lock();
        try {
            for (Object layer : ((SectionBuffersAccessor) sections).vitaminmcp$chunkUberBuffers().values()) {
                LayerBuffersAccessor buffers = (LayerBuffersAccessor) layer;
                if (waits(buffers.vitaminmcp$vertexBuffer()) || waits(buffers.vitaminmcp$indexBuffer())) {
                    return false;
                }
            }
            return true;
        } finally {
            sections.unlock();
        }
    }

    private static boolean waits(UberGpuBuffer<?> buffer) {
        return buffer != null && !((StagedUploadsAccessor) buffer).vitaminmcp$stagedAllocations().isEmpty();
    }
}
