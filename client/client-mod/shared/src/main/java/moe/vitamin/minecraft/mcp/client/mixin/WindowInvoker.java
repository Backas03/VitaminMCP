package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.Window;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Window.class)
public interface WindowInvoker {

    @Invoker("onFramebufferResize")
    void vitaminmcp$onFramebufferResize(long window, int width, int height);
}
