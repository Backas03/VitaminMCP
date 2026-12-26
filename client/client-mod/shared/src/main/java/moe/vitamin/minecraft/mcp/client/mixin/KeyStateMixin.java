package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(InputConstants.class)
abstract class KeyStateMixin {

    @Inject(method = "isKeyDown(JI)Z", at = @At("HEAD"), cancellable = true)
    private static void vitaminmcp$heldByControl(
            long window, int keyCode, CallbackInfoReturnable<Boolean> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.answersKeys()) {
            callback.setReturnValue(control.holdsKey(keyCode));
        }
    }
}
