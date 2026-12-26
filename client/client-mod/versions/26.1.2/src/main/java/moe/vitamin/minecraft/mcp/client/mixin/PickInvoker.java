package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface PickInvoker {

    @Invoker("pick")
    void vitaminmcp$pick(float partialTicks);
}
