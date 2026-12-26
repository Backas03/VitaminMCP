package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(KeyboardHandler.class)
public interface KeyboardHandlerInvoker {

    @Accessor("debugCrashKeyTime")
    void vitaminmcp$crashKeyHeldSince(long millis);

    @Invoker("charTyped")
    void vitaminmcp$charTyped(long window, int codePoint, int modifiers);
}
