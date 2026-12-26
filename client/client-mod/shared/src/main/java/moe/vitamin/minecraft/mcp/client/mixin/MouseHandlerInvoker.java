package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MouseHandler.class)
public interface MouseHandlerInvoker {

    @Invoker("onPress")
    void vitaminmcp$onPress(long window, int button, int action, int modifiers);

    @Invoker("onMove")
    void vitaminmcp$onMove(long window, double x, double y);

    @Invoker("onScroll")
    void vitaminmcp$onScroll(long window, double horizontal, double vertical);
}
