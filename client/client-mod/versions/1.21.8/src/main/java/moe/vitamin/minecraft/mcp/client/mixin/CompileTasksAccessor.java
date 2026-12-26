package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.List;
import net.minecraft.client.renderer.chunk.CompileTaskDynamicQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(CompileTaskDynamicQueue.class)
public interface CompileTasksAccessor {

    @Accessor("tasks")
    List<SectionRenderDispatcher.RenderSection.CompileTask> vitaminmcp$tasks();
}
