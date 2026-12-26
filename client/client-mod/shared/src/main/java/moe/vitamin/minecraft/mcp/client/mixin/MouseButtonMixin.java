package moe.vitamin.minecraft.mcp.client.mixin;

import moe.vitamin.minecraft.mcp.client.ClientControl;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseButtonMixin {

    @Inject(
            method = "onPress(JIII)V",
            at = @At("HEAD"),
            cancellable = true)
    private void vitaminmcp$dropForeignButton(long window, int button, int action, int modifiers, CallbackInfo callback) {
        ClientControl control = ClientControl.active();
        if (control != null && control.dropsButton(button, action)) {
            callback.cancel();
        }
    }
}
