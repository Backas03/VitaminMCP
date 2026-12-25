package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseMoveMixin {

    @Inject(method = "onMove(JDD)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignMove(long window, double x, double y, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsMouseMove()) {
            callback.cancel();
        }
    }
}
