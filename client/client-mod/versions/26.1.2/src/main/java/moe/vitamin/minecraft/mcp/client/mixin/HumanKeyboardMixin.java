package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class HumanKeyboardMixin {

    @Inject(method = "keyPress(JILnet/minecraft/client/input/KeyEvent;)V", at = @At("HEAD"), cancellable = true)
    private void vitaminmcp$dropForeignKey(
            long window, int action, KeyEvent event, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsKey(event.key(), action)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "charTyped(JLnet/minecraft/client/input/CharacterEvent;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$dropForeignText(long window, CharacterEvent event, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsHumanInput()) {
            callback.cancel();
        }
    }
}
