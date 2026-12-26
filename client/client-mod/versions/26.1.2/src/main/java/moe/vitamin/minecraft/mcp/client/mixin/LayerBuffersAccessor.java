package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(targets = "net.minecraft.client.renderer.chunk.SectionRenderDispatcher$SectionUberBuffers")
public interface LayerBuffersAccessor {

    @Accessor("vertexBuffer")
    UberGpuBuffer<?> vitaminmcp$vertexBuffer();

    @Accessor("indexBuffer")
    UberGpuBuffer<?> vitaminmcp$indexBuffer();
}
