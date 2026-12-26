package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MouseHandler.class)
public interface MouseHandlerInvoker {

    @Invoker("onButton")
    void vitaminmcp$onButton(long window, MouseButtonInfo button, int action);

    @Invoker("onMove")
    void vitaminmcp$onMove(long window, double x, double y);

    @Invoker("onScroll")
    void vitaminmcp$onScroll(long window, double horizontal, double vertical);
}
