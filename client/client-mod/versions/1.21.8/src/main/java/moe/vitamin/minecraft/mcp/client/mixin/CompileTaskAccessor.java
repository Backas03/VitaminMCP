package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.RenderSection.CompileTask.class)
public interface CompileTaskAccessor {

    @Accessor("isCancelled")
    AtomicBoolean vitaminmcp$isCancelled();
}
