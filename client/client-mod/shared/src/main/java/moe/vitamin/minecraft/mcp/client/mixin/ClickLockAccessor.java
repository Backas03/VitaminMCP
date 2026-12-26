package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Minecraft.class)
public interface ClickLockAccessor {

    @Accessor("missTime")
    int vitaminmcp$missTime();
}
