package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class HumanKeyboardMixin {

    @Inject(method = "keyPress(JIIII)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignKey(
            long window, int key, int scancode, int action, int modifiers, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsKey(key, action)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "charTyped(JII)V",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$dropForeignText(long window, int codePoint, int modifiers, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }
}
