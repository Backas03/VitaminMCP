package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RenderSystem.class)
abstract class FlipMixin {

    @Inject(method = "flipFrame", at = @At("HEAD"))
    private static void vitaminmcp$beforeFlip(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.beforeFlip();
        }
    }
}
