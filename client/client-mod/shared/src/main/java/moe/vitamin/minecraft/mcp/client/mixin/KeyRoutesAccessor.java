package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.Map;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(KeyMapping.class)
public interface KeyRoutesAccessor {

    @Accessor("MAP")
    static Map<InputConstants.Key, Object> vitaminmcp$routes() {
        throw new AssertionError();
    }
}
