package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(InputConstants.class)
abstract class CursorGrabMixin {

    @Inject(method = "grabOrReleaseMouse(Lcom/mojang/blaze3d/platform/Window;IDD)V", at = @At("HEAD"), cancellable = true)
    private static void vitaminmcp$leaveTheCursorOfOthers(
            Window window, int mode, double x, double y, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.postponesCursor(mode, x, y)) {
            callback.cancel();
        }
    }
}
