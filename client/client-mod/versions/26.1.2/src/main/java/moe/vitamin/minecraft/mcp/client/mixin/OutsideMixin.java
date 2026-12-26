package moe.vitamin.minecraft.mcp.client.mixin;

import java.net.URI;
import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Util.OS.class)
abstract class OutsideMixin {

    @Inject(method = "openUri(Ljava/net/URI;)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$openNothingOutside(URI address, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.refusesToOpen(address)) {
            callback.cancel();
        }
    }
}
