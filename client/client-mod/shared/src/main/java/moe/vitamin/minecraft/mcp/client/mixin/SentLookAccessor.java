package moe.vitamin.minecraft.mcp.client.mixin;

import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LocalPlayer.class)
public interface SentLookAccessor {

    @Accessor("yRotLast")
    float vitaminmcp$sentYaw();

    @Accessor("xRotLast")
    float vitaminmcp$sentPitch();
}
