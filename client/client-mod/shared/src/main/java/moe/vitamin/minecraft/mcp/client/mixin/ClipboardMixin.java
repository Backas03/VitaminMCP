package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(KeyboardHandler.class)
abstract class ClipboardMixin {

    @Inject(method = "getClipboard()Ljava/lang/String;", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$pasteOwn(CallbackInfoReturnable<String> callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.ownsClipboard()) {
            callback.setReturnValue(control.clipboard());
        }
    }

    @Inject(method = "setClipboard(Ljava/lang/String;)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$copyOwn(String text, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.ownsClipboard()) {
            control.copy(text);
            callback.cancel();
        }
    }
}
