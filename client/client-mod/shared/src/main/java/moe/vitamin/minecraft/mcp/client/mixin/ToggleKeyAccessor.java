package moe.vitamin.minecraft.mcp.client.mixin;

import java.util.function.BooleanSupplier;
import net.minecraft.client.ToggleKeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ToggleKeyMapping.class)
public interface ToggleKeyAccessor {

    @Accessor("needsToggle")
    BooleanSupplier vitaminmcp$toggles();

    @Invoker("reset")
    void vitaminmcp$reset();
}
