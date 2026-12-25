package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class LostFocusMixin {

    @Inject(method = "isWindowActive()Z", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$staysActive(CallbackInfoReturnable<Boolean> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.onAllowedServer()) {
            callback.setReturnValue(true);
        }
    }
}
