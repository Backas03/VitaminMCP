package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.renderer.chunk.CompileTaskDynamicQueue;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.class)
public interface CompileQueueAccessor {

    @Accessor("compileQueue")
    CompileTaskDynamicQueue vitaminmcp$compileQueue();
}
