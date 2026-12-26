package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.vertex.UberGpuBuffer;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(UberGpuBuffer.class)
public interface StagedUploadsAccessor {

    @Accessor("stagedAllocations")
    Object2ObjectOpenHashMap<?, ?> vitaminmcp$stagedAllocations();
}
