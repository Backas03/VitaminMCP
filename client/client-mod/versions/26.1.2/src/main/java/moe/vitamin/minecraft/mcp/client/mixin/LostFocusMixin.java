package moe.vitamin.minecraft.mcp.client.mixin;

import com.mojang.blaze3d.platform.Window;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Window.class)
abstract class LostFocusMixin {

    @Inject(method = "isFocused()Z", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$staysActive(CallbackInfoReturnable<Boolean> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.onAllowedServer()) {
            callback.setReturnValue(true);
        }
    }
}
