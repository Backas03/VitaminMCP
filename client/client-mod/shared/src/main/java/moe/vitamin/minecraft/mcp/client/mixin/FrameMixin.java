package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class FrameMixin {

    @Inject(method = "runTick(Z)V", at = @At("HEAD"))
    private void vitaminmcp$frameStarted(boolean advanceGameTime, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && advanceGameTime) {
            control.frameStarted();
        }
    }

    @Inject(method = "runTick(Z)V", at = @At("RETURN"))
    private void vitaminmcp$frameFinished(boolean advanceGameTime, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && advanceGameTime) {
            control.frameFinished();
        }
    }

    @Inject(method = "tick()V", at = @At("HEAD"))
    private void vitaminmcp$tick(CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null) {
            control.tick();
        }
    }
}
