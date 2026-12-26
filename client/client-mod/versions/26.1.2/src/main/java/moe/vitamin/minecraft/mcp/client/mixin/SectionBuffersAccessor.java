package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.Map;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(SectionRenderDispatcher.class)
public interface SectionBuffersAccessor {

    @Accessor("chunkUberBuffers")
    Map<?, ?> vitaminmcp$chunkUberBuffers();
}
