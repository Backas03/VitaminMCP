package moe.vitamin.minecraft.mcp.client.game;

import moe.vitamin.minecraft.mcp.client.mixin.CompileQueueAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.CompileTaskAccessor;
import moe.vitamin.minecraft.mcp.client.mixin.CompileTasksAccessor;
import net.minecraft.client.renderer.chunk.CompileTaskDynamicQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

final class SectionWork {

    private SectionWork() {
    }

    static boolean allCompiled(SectionRenderDispatcher sections) {
        CompileTaskDynamicQueue queue = ((CompileQueueAccessor) sections).vitaminmcp$compileQueue();
        synchronized (queue) {
            return ((CompileTasksAccessor) queue).vitaminmcp$tasks().stream()
                    .allMatch(task -> ((CompileTaskAccessor) task).vitaminmcp$isCancelled().get());
        }
    }

    static boolean allUploaded(SectionRenderDispatcher sections) {
        return sections.getToUpload() == 0;
    }
}
